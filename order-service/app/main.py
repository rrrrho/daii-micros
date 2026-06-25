from fastapi import FastAPI, HTTPException, status
from pydantic import BaseModel
from typing import Dict, List
import uuid
import asyncio
from app.services.communication import communication_service

app = FastAPI(title="Order Service", version="1.0.0")

# In-memory database
orders_db: Dict[str, dict] = {}

class OrderCreate(BaseModel):
    product_id: str
    quantity: int

class OrderResponse(BaseModel):
    id: str
    product_id: str
    quantity: int
    status: str

@app.on_event("startup")
def startup_event():
    loop = asyncio.get_running_loop()
    communication_service.start(loop)

@app.post("/orders", response_model=OrderResponse, status_code=status.HTTP_200_OK)
async def create_order(order_data: OrderCreate):
    if order_data.quantity <= 0:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Quantity must be greater than zero."
        )

    # 1. Create order with PENDING status
    order_id = str(uuid.uuid4())
    order = {
        "id": order_id,
        "product_id": order_data.product_id,
        "quantity": order_data.quantity,
        "status": "PENDING"
    }
    orders_db[order_id] = order
    print(f"[Order Service] Created order {order_id} with status: {order['status']}")

    # 2. Publish event to Core and await response from Inventory Service via RabbitMQ
    try:
        success = await communication_service.publish_and_wait(order_data.product_id)
    except Exception as e:
        print(f"[Order Service] Error during communication: {e}")
        order["status"] = "FAILED"
        orders_db[order_id] = order
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail=f"Communication failed: {str(e)}"
        )

    if not success:
        # Stock reservation was unsuccessful (e.g. OUT_OF_STOCK)
        order["status"] = "REJECTED"
        orders_db[order_id] = order
        print(f"[Order Service] Order {order_id} reservation failed. Status: {order['status']}")
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="Stock reservation failed (out of stock or product not found)."
        )

    # 3. Update order status to STOCKED on successful reservation response
    order["status"] = "STOCKED"
    orders_db[order_id] = order
    print(f"[Order Service] Updated order {order_id} status to: {order['status']}")

    # 4. Return the order with 200 OK
    return order

@app.get("/orders", response_model=List[OrderResponse])
def get_orders():
    return list(orders_db.values())

@app.get("/orders/{order_id}", response_model=OrderResponse)
def get_order(order_id: str):
    if order_id not in orders_db:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"Order with ID {order_id} not found."
        )
    return orders_db[order_id]
