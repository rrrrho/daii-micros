import os
import json
import uuid
import threading
import asyncio
import requests
import pika
from dotenv import load_dotenv

# Load environment variables
load_dotenv()

CORE_TOKEN = os.getenv("CORE_TOKEN")
CORE_URL = os.getenv("CORE__URL") or os.getenv("CORE_URL")
RABBIT_HOST = os.getenv("RABBIT_HOST")
RABBIT_PORT = int(os.getenv("RABBIT_PORT", "5672"))
RABBIT_USER = os.getenv("RABBIT_USER")
RABBIT_PASSWORD = os.getenv("RABBIT_PASSWORD")

class CommunicationService:
    def __init__(self):
        # Map of correlation_id -> asyncio.Future
        self.pending_requests = {}
        self.loop = None
        self.connection = None
        self.channel = None
        self.thread = None

    def start(self, loop):
        self.loop = loop
        self.thread = threading.Thread(target=self._run_consumer, daemon=True)
        self.thread.start()

    def _run_consumer(self):
        print(f"[Order Service] RabbitMQ connecting to {RABBIT_HOST}:{RABBIT_PORT}...")
        credentials = pika.PlainCredentials(RABBIT_USER, RABBIT_PASSWORD)
        parameters = pika.ConnectionParameters(
            host=RABBIT_HOST,
            port=RABBIT_PORT,
            credentials=credentials,
            heartbeat=600,
            blocked_connection_timeout=300
        )
        
        try:
            self.connection = pika.BlockingConnection(parameters)
            self.channel = self.connection.channel()
            
            queue_name = "payment-service.responses"
            # Ensure the queue exists
            self.channel.queue_declare(queue=queue_name, durable=True)
            
            self.channel.basic_consume(
                queue=queue_name,
                on_message_callback=self._on_message,
                auto_ack=False
            )
            
            print(f"[Order Service] RabbitMQ listening on queue '{queue_name}'...")
            self.channel.start_consuming()
        except Exception as e:
            print(f"[Order Service] RabbitMQ consumer error: {e}")

    def _on_message(self, ch, method, properties, body):
        try:
            print(f"[Order Service] Received message from RabbitMQ: {body.decode()}")
            data = json.loads(body.decode())
            
            # Verify event type name
            event_type_name = data.get("event_type_name")
            if event_type_name != "update-stock.response":
                print(f"[Order Service] Ignored message with unexpected event type: {event_type_name}")
                ch.basic_ack(delivery_tag=method.delivery_tag)
                return

            # Check if payload is nested json string or dictionary
            payload_data = {}
            if "payload" in data:
                payload_val = data["payload"]
                if isinstance(payload_val, str):
                    try:
                        payload_data = json.loads(payload_val)
                    except json.JSONDecodeError:
                        payload_data = {"raw": payload_val}
                elif isinstance(payload_val, dict):
                    payload_data = payload_val
            else:
                payload_data = data
                
            status = payload_data.get("status")
            correlation_id = payload_data.get("correlation_id")
            print(f"[Order Service] Parsed status: {status}, correlation_id: {correlation_id}")
            
            # Resolve the specific pending request matching correlation_id
            if correlation_id and correlation_id in self.pending_requests:
                future = self.pending_requests.pop(correlation_id)
                success = (status == "OK")
                self.loop.call_soon_threadsafe(future.set_result, success)
            else:
                print(f"[Order Service] Warning: Received response for unknown/expired correlation_id: {correlation_id}")
                
            ch.basic_ack(delivery_tag=method.delivery_tag)
        except Exception as e:
            print(f"[Order Service] Error processing RabbitMQ message: {e}")
            ch.basic_nack(delivery_tag=method.delivery_tag, requeue=False)

    async def publish_and_wait(self, product_id: str) -> bool:
        correlation_id = str(uuid.uuid4())
        
        # Create a future to wait for response
        future = self.loop.create_future()
        self.pending_requests[correlation_id] = future
        
        # Try to parse product_id as int if it's numeric, otherwise keep string
        try:
            prod_id_val = int(product_id)
        except ValueError:
            prod_id_val = product_id

        # Include correlation_id in payload JSON
        payload_str = json.dumps({
            "id": prod_id_val,
            "correlation_id": correlation_id
        })
        
        headers = {
            "Authorization": f"Bearer {CORE_TOKEN}",
            "Content-Type": "application/json"
        }
        
        body = {
            "event_type_id": 2,
            "publisher_module": "payments-service",
            "payload": payload_str
        }
        
        post_url = f"{CORE_URL}/events/log"
        print(f"[Order Service] Publishing event (Correlation ID: {correlation_id}) to {post_url}...")
        
        try:
            response = await self.loop.run_in_executor(
                None,
                lambda: requests.post(post_url, json=body, headers=headers, timeout=15)
            )
            print(f"[Order Service] Core API response: status={response.status_code}, body={response.text}")
            if response.status_code not in (200, 201):
                self.pending_requests.pop(correlation_id, None)
                raise Exception(f"Core API request failed with status {response.status_code}: {response.text}")
        except Exception as e:
            self.pending_requests.pop(correlation_id, None)
            raise e
            
        # Wait for the RabbitMQ response
        try:
            success = await asyncio.wait_for(future, timeout=25.0)
            return success
        except asyncio.TimeoutError:
            # Timeout reached, clean up request map
            self.pending_requests.pop(correlation_id, None)
            raise Exception("Timeout waiting for response from stock service.")
        finally:
            # Always ensure cleanup
            self.pending_requests.pop(correlation_id, None)

communication_service = CommunicationService()
