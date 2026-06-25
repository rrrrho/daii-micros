package com.example.inventory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

@Component
public class InventoryListener {

    private static final Logger log = LoggerFactory.getLogger(InventoryListener.class);
    private final ProductService productService;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    @Value("${CORE_URL:${CORE__URL:}}")
    private String coreUrl;

    @Value("${CORE_TOKEN}")
    private String coreToken;

    public InventoryListener(ProductService productService, ObjectMapper objectMapper) {
        this.productService = productService;
        this.objectMapper = objectMapper;
        this.restTemplate = new RestTemplate();
    }

    @RabbitListener(queues = "stock-service.requests")
    public void receiveMessage(String message) {
        log.info("[Inventory Service] Received message from RabbitMQ: {}", message);
        String productId = null;
        String correlationId = null;

        try {
            JsonNode rootNode = objectMapper.readTree(message);
            
            // Verify event type name
            JsonNode eventNameNode = rootNode.get("event_type_name");
            if (eventNameNode == null || !"update-stock.request".equals(eventNameNode.asText())) {
                log.warn("[Inventory Service] Ignored message with unexpected event type: {}", eventNameNode);
                return;
            }
            
            // Extract payload, supporting both stringified and nested objects
            JsonNode payloadNode = rootNode.get("payload");
            if (payloadNode != null) {
                if (payloadNode.isTextual()) {
                    String payloadStr = payloadNode.asText();
                    try {
                        JsonNode innerNode = objectMapper.readTree(payloadStr);
                        productId = extractProductId(innerNode);
                        correlationId = extractCorrelationId(innerNode);
                    } catch (Exception ex) {
                        log.warn("[Inventory Service] Failed to parse payload string as JSON: {}", payloadStr);
                    }
                } else {
                    productId = extractProductId(payloadNode);
                    correlationId = extractCorrelationId(payloadNode);
                }
            } else {
                productId = extractProductId(rootNode);
                correlationId = extractCorrelationId(rootNode);
            }

            if (productId == null) {
                log.error("[Inventory Service] Product ID not found in the message.");
                publishResponseToCore("ERROR", correlationId);
                return;
            }

            log.info("[Inventory Service] Attempting to reserve stock for product: {} (Correlation ID: {})", productId, correlationId);
            String result = productService.reserveProduct(productId);
            log.info("[Inventory Service] Reservation result: {}", result);

            if ("STOCK_RESERVED".equals(result)) {
                publishResponseToCore("OK", correlationId);
            } else {
                // If not successful (out of stock or not found), send ERROR to avoid order-service timeout
                publishResponseToCore("ERROR", correlationId);
            }

        } catch (Exception e) {
            log.error("[Inventory Service] Error processing RabbitMQ message: ", e);
            publishResponseToCore("ERROR", correlationId);
        }
    }

    private String extractProductId(JsonNode node) {
        JsonNode idNode = node.get("id");
        if (idNode != null) {
            return idNode.asText();
        }
        idNode = node.get("productId");
        if (idNode != null) {
            return idNode.asText();
        }
        return null;
    }

    private String extractCorrelationId(JsonNode node) {
        JsonNode correlationNode = node.get("correlation_id");
        if (correlationNode != null) {
            return correlationNode.asText();
        }
        return null;
    }

    private void publishResponseToCore(String status, String correlationId) {
        try {
            String targetUrl = coreUrl;
            if (!targetUrl.endsWith("/")) {
                targetUrl += "/";
            }
            targetUrl += "events/log";

            log.info("[Inventory Service] Publishing response to Core API ({}) with status: {}, correlationId: {}", targetUrl, status, correlationId);

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(coreToken);
            headers.setContentType(MediaType.APPLICATION_JSON);

            // Construct payload JSON object safely
            Map<String, String> payloadMap = new HashMap<>();
            payloadMap.put("status", status);
            if (correlationId != null) {
                payloadMap.put("correlation_id", correlationId);
            }
            String payloadJsonStr = objectMapper.writeValueAsString(payloadMap);

            Map<String, Object> body = new HashMap<>();
            body.put("event_type_id", 3);
            body.put("publisher_module", "stock-service");
            body.put("payload", payloadJsonStr);

            HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(targetUrl, requestEntity, String.class);

            log.info("[Inventory Service] Core API response: status={}, body={}", response.getStatusCode(), response.getBody());
        } catch (Exception e) {
            log.error("[Inventory Service] Failed to publish response to Core API: ", e);
        }
    }
}
