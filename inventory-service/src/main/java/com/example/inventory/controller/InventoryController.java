package com.example.inventory.controller;

import com.example.inventory.model.Product;
import com.example.inventory.model.ReservationResponse;
import com.example.inventory.service.ProductService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collection;

@RestController
@RequestMapping("/products")
public class InventoryController {

    private final ProductService productService;

    public InventoryController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    public Collection<Product> getAllProducts() {
        return productService.getAllProducts();
    }

    @PostMapping("/{id}/reserve")
    public ResponseEntity<ReservationResponse> reserveProduct(@PathVariable("id") String id) {
        String result = productService.reserveProduct(id);

        switch (result) {
            case "PRODUCT_NOT_FOUND":
                return ResponseEntity
                        .status(HttpStatus.NOT_FOUND)
                        .body(new ReservationResponse("PRODUCT_NOT_FOUND"));
            case "OUT_OF_STOCK":
                return ResponseEntity
                        .status(HttpStatus.UNPROCESSABLE_ENTITY)
                        .body(new ReservationResponse("OUT_OF_STOCK"));
            case "STOCK_RESERVED":
                return ResponseEntity
                        .ok(new ReservationResponse("STOCK_RESERVED"));
            default:
                return ResponseEntity
                        .status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .build();
        }
    }
}
