package com.ruben.shop.inventory.infrastructure.batch;

/** Una línea del CSV. lineNumber es la línea física del fichero (la cabecera es la 1). */
record StockLine(int lineNumber, String productId, int quantity, String supplierRef) {
}
