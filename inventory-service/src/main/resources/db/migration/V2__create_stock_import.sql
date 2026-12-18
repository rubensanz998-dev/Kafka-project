-- Una fila por línea del CSV ya aplicada, en la misma transacción que el cambio de stock.
-- La PK impide aplicar dos veces una línea aunque el job se relance.
CREATE TABLE stock_import_line (
    process_date DATE         NOT NULL,
    line_number  INTEGER      NOT NULL,
    product_id   VARCHAR(100) NOT NULL,
    quantity     INTEGER      NOT NULL,
    supplier_ref TEXT         NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (process_date, line_number)
);

-- Líneas saltadas: raw_line si no se pudo leer, product_id si se leyó pero no es válida.
CREATE TABLE stock_import_error (
    process_date DATE         NOT NULL,
    line_number  INTEGER      NOT NULL,
    raw_line     VARCHAR(500),
    product_id   VARCHAR(500),
    reason       VARCHAR(500) NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (process_date, line_number)
);
