package com.ruben.shop.inventory.application;

import com.ruben.shop.inventory.domain.Product;
import com.ruben.shop.inventory.domain.ProductRepository;
import org.junit.jupiter.api.Test;

import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RestockServiceTest {

    private final ProductRepository products = mock(ProductRepository.class);
    private final RestockService service = new RestockService(products);

    @Test
    void loadsTheProductRestocksItAndSavesIt() {
        var product = new Product("PHONE", 5);
        when(products.findById("PHONE")).thenReturn(Optional.of(product));

        service.restock("PHONE", 3);

        assertThat(product.stock()).isEqualTo(8);
        verify(products).save(product);
    }

    @Test
    void savesNothingWhenTheProductIsUnknownOrTheQuantityIsInvalid() {
        when(products.findById("PHONE")).thenReturn(Optional.of(new Product("PHONE", 5)));

        assertThatThrownBy(() -> service.restock("NOPE", 1)).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> service.restock("PHONE", 0)).isInstanceOf(IllegalArgumentException.class);

        verify(products, never()).save(any());
    }
}
