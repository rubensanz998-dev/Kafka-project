package com.ruben.shop.inventory.infrastructure.batch;

import com.ruben.shop.inventory.domain.ProductRepository;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.stereotype.Component;

/** Filtra las líneas que el caso de uso rechazaría, para saltarlas antes de escribir el chunk. */
@Component
class StockLineProcessor implements ItemProcessor<StockLine, StockLine> {

    private final ProductRepository products;

    StockLineProcessor(ProductRepository products) {
        this.products = products;
    }

    @Override
    public StockLine process(StockLine line) {
        if (line.quantity() < 1) {
            throw new InvalidStockLineException("La cantidad debe ser al menos 1: " + line.quantity());
        }
        if (products.findById(line.productId()).isEmpty()) {
            throw new InvalidStockLineException("Producto desconocido");
        }
        return line;
    }
}
