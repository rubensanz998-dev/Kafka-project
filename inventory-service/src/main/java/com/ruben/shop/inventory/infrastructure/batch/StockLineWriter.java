package com.ruben.shop.inventory.infrastructure.batch;

import com.ruben.shop.inventory.application.RestockService;
import jakarta.persistence.EntityManager;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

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
        var newLines = chunk.getItems().stream().filter(this::register).toList();
        if (RetrySynchronizationManager.getContext().getRetryCount() > 0) {
            lockProducts(newLines);
        }
        // Hibernate reutilizaría el producto que leyó el processor al empezar el chunk: se relee justo antes de sumar
        // para dejar el menor tiempo posible a un conflicto con los consumidores de Kafka.
        entityManager.clear();
        newLines.forEach(line -> restockService.restock(line.productId(), line.quantity()));
        // Sin este flush el conflicto de @Version saltaría en el commit, donde el retry del step ya no actúa.
        // Uno por chunk, y al final, para bloquear las filas de product el menor tiempo posible.
        entityManager.flush();
    }

    /**
     * El primer intento es optimista. Si choca, el siguiente bloquea las filas: con muchos pedidos del mismo producto,
     * repetir sin más volvería a chocar hasta agotar los reintentos. En orden, para que dos chunks no se interbloqueen.
     */
    private void lockProducts(List<? extends StockLine> lines) {
        if (!lines.isEmpty()) {
            jdbc.sql("SELECT id FROM product WHERE id IN (:ids) ORDER BY id FOR UPDATE")
                    .param("ids", lines.stream().map(StockLine::productId).distinct().toList())
                    .query(String.class).list();
        }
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
