package com.ruben.shop.inventory.infrastructure.batch;

import com.ruben.shop.inventory.domain.Product;
import com.ruben.shop.inventory.domain.ProductRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StockLineProcessorTest {

    private final ProductRepository products = mock(ProductRepository.class);
    private final StockLineProcessor processor = new StockLineProcessor(products);

    @Test
    void validLinePassesUnchanged() {
        when(products.findById("PHONE")).thenReturn(Optional.of(new Product("PHONE", 5)));
        var line = new StockLine(2, "PHONE", 1, "ALB-1");

        assertThat(processor.process(line)).isSameAs(line);
    }

    @Test
    void zeroQuantityIsInvalid() {
        assertThatThrownBy(() -> processor.process(new StockLine(2, "PHONE", 0, "ALB-1")))
                .isInstanceOf(InvalidStockLineException.class).hasMessageContaining("al menos 1");
    }

    @Test
    void unknownProductIsInvalid() {
        assertThatThrownBy(() -> processor.process(new StockLine(2, "NOPE", 1, "ALB-1")))
                .isInstanceOf(InvalidStockLineException.class).hasMessage("Producto desconocido");
    }
}
