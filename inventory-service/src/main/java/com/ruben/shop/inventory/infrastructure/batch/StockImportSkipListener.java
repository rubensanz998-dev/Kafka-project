package com.ruben.shop.inventory.infrastructure.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/** Deja rastro de cada línea saltada. Spring Batch lo llama dentro de la transacción del chunk. */
@Component
@StepScope
class StockImportSkipListener implements SkipListener<StockLine, StockLine> {

    private static final Logger log = LoggerFactory.getLogger(StockImportSkipListener.class);
    private static final int MAX_LENGTH = 500;

    private final JdbcClient jdbc;
    private final LocalDate processDate;

    StockImportSkipListener(JdbcClient jdbc, @Value("#{jobParameters['processDate']}") LocalDate processDate) {
        this.jdbc = jdbc;
        this.processDate = processDate;
    }

    @Override
    public void onSkipInRead(Throwable t) {
        // El step solo salta en lectura FlatFileParseException.
        var e = (FlatFileParseException) t;
        save(e.getLineNumber(), e.getInput(), null, "Línea mal formada: " + e.getCause().getMessage());
    }

    @Override
    public void onSkipInProcess(StockLine line, Throwable t) {
        save(line.lineNumber(), null, line.productId(), t.getMessage());
    }

    private void save(int lineNumber, String rawLine, String productId, String reason) {
        jdbc.sql("""
                        INSERT INTO stock_import_error (process_date, line_number, raw_line, product_id, reason)
                        VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(processDate, lineNumber, clean(rawLine), clean(productId), clean(reason))
                .update();
        log.warn("Importación de stock {}: línea {} saltada", processDate, lineNumber);
    }

    /** Sin caracteres nulos (PostgreSQL no los admite en texto) y recortado a lo que cabe en la columna. */
    private static String clean(String text) {
        if (text == null) {
            return null;
        }
        var clean = text.replace("\0", "");
        return clean.length() > MAX_LENGTH ? clean.substring(0, MAX_LENGTH) : clean;
    }
}
