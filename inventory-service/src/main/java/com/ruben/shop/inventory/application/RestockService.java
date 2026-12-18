package com.ruben.shop.inventory.application;

import com.ruben.shop.inventory.domain.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Caso de uso: reponer stock de un producto. */
@Service
@Transactional
public class RestockService {

    private final ProductRepository products;

    public RestockService(ProductRepository products) {
        this.products = products;
    }

    public void restock(String productId, int quantity) {
        var product = products.findById(productId).orElseThrow();
        product.restock(quantity);
        products.save(product);
    }
}
