package com.ruben.shop.inventory.domain;

import java.util.List;
import java.util.Optional;

/** Puerto de salida. */
public interface ProductRepository {

    Optional<Product> findById(String id);

    /** Lee el producto y lo bloquea hasta el final de la transacción: quien quiera modificarlo espera su turno. */
    Optional<Product> findByIdForUpdate(String id);

    List<Product> findAll();

    void save(Product product);
}
