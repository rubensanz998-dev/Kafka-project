package com.ruben.shop.inventory;

import com.ruben.shop.inventory.application.InventoryService;
import com.ruben.shop.inventory.application.ReserveStockCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Base de datos propia: las transacciones se confirman y ensuciarían los demás tests. */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:concurrencydb;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH")
@ActiveProfiles("test")
class StockConcurrencyTest {

    @Autowired
    InventoryService inventory;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate transaction;

    @Test
    void reservationAndReleaseWaitForAnotherTransactionInsteadOfFailing() {
        whileAnotherTransactionAddsTenPhones(() -> inventory.reserveStock(
                new ReserveStockCommand("o1", "c1", "PHONE", 2, new BigDecimal("300"))));
        assertThat(inventory.currentStock()).as("5 + 10 - 2").containsEntry("PHONE", 13);

        whileAnotherTransactionAddsTenPhones(() -> inventory.releaseReservation("o1"));
        assertThat(inventory.currentStock()).as("13 + 10 + 2").containsEntry("PHONE", 25);
    }

    /** Como la importación de stock: modifica el producto y confirma con el caso de uso ya en marcha. */
    private void whileAnotherTransactionAddsTenPhones(Runnable useCase) {
        var concurrent = transaction.execute(tx -> {
            jdbc.sql("UPDATE product SET stock = stock + 10, version = version + 1 WHERE id = 'PHONE'").update();
            var running = CompletableFuture.runAsync(useCase);
            // No se confirma hasta que el caso de uso está de verdad esperando a esta transacción.
            await().until(() -> jdbc.sql("SELECT COUNT(*) FROM information_schema.sessions WHERE blocker_id IS NOT NULL")
                    .query(Integer.class).single() > 0);
            return running;
        });
        concurrent.join();
    }
}
