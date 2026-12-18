package com.ruben.shop.inventory.infrastructure.batch;

/** La línea se lee bien pero no se puede aplicar: se salta y queda en stock_import_error. */
class InvalidStockLineException extends RuntimeException {

    InvalidStockLineException(String reason) {
        super(reason);
    }
}
