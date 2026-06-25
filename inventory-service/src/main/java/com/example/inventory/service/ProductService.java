package com.example.inventory.service;

import com.example.inventory.model.Product;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProductService {

    private final ConcurrentHashMap<String, Product> productsDb = new ConcurrentHashMap<>();

    public ProductService() {
        // Pre-populate database with test products
        productsDb.put("prod-101", new Product("prod-101", "Laptop", 5));
        productsDb.put("prod-102", new Product("prod-102", "Keyboard", 0)); // Out of stock
        productsDb.put("prod-103", new Product("prod-103", "Mouse", 10));
    }

    public Collection<Product> getAllProducts() {
        return productsDb.values();
    }

    public String reserveProduct(String id) {
        Product product = productsDb.get(id);

        if (product == null) {
            return "PRODUCT_NOT_FOUND";
        }

        synchronized (product) {
            if (product.getStock() <= 0) {
                return "OUT_OF_STOCK";
            }

            product.setStock(product.getStock() - 1);
            return "STOCK_RESERVED";
        }
    }
}
