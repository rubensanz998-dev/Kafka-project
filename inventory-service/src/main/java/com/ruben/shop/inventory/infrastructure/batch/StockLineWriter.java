package com.ruben.shop.inventory.infrastructure.batch;

import com.ruben.shop.inventory.application.RestockService;
import jakarta.persistence.EntityManager;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/**
 * Aplica cada reposición y la registra en stock_import_line, en la transacción del chunk.
 * Es {@code @Repository} para que Spring traduzca el fallo del flush a OptimisticLockingFailureException.
 */
@Repository
@StepScope
class StockLineWriter implements ItemWriter<StockLine> {

    private final RestockService restockService;
    private final JdbcClient jdbc;
    private final EntityManager entityManager;
    private final LocalDate processDate;

    StockLineWriter(RestockService restockService, JdbcClient jdbc, EntityManager entityManager,
                    @Value("#{jobParameters['processDate']}") LocalDate processDate) {
        this.restockService = restockService;
        this.jdbc = jdbc;
        this.entityManager = entityManager;
        this.processDate = processDate;
    }

    @Override
    public void write(Chunk<? extends StockLine> chunk) {
        for (var line : chunk) {
            if (register(line)) {
                restockService.restock(line.productId(), line.quantity());
            }
        }
        // Sin este flush el conflicto de @Version saltaría en el commit, donde el retry del step ya no actúa.
        // Uno por chunk, y al final, para bloquear las filas de product el menor tiempo posible.
        entityManager.flush();
    }

    /** @return false si la línea ya se había aplicado para esta fecha. */
    private boolean register(StockLine line) {
        return jdbc.sql("""
                        INSERT INTO stock_import_line (process_date, line_number, product_id, quantity, supplier_ref)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(processDate, line.lineNumber(), line.productId(), line.quantity(), line.supplierRef())
                .update() == 1;
    }
}
