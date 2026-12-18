package com.ruben.shop.inventory.infrastructure.batch;

import com.ruben.shop.inventory.application.InventoryService;
import com.ruben.shop.inventory.application.RestockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.JobRepositoryTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

/** El job completo sobre H2. Base de datos propia: el job confirma sus transacciones y ensuciaría los demás tests. */
@SpringBatchTest
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:batchdb;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
        "stock-import.chunk-size=2",
        "stock-import.skip-limit=3"})
@ActiveProfiles("test")
class StockImportJobTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 18);
    private static final String HEADER = "productId;quantity;supplierRef\n";

    @Autowired
    JobLauncherTestUtils jobLauncher;
    @Autowired
    JobRepositoryTestUtils jobRepository;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    InventoryService inventory;
    @Autowired
    PlatformTransactionManager transactionManager;
    @MockitoSpyBean
    RestockService restockService;
    @TempDir
    Path dir;

    @BeforeEach
    void cleanDatabase() {
        jobRepository.removeJobExecutions();
        jdbc.sql("DELETE FROM stock_import_line").update();
        jdbc.sql("DELETE FROM stock_import_error").update();
        jdbc.sql("UPDATE product SET stock = 10").update();
    }

    private JobParameters parameters(String csv) throws IOException {
        var file = Files.writeString(dir.resolve("restock.csv"), csv);
        return new JobParametersBuilder().addLocalDate("processDate", DATE)
                .addString("file", file.toString(), false).toJobParameters();
    }

    private List<Integer> lineNumbers(String table) {
        return jdbc.sql("SELECT line_number FROM " + table + " ORDER BY line_number").query(Integer.class).list();
    }

    @Test
    void validFileUpdatesStock() throws Exception {
        var job = jobLauncher.launchJob(parameters(HEADER + "PHONE;1;A\nMOUSE;2;A\nPHONE;3;B\n"));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(inventory.currentStock()).isEqualTo(Map.of("LAPTOP", 10, "PHONE", 14, "MOUSE", 12));
        assertThat(job.getStepExecutions().iterator().next().getReadCount()).isEqualTo(3);
        assertThat(job.getStepExecutions().iterator().next().getWriteCount()).isEqualTo(3);
        assertThat(job.getStepExecutions().iterator().next().getSkipCount()).isZero();
        assertThat(lineNumbers("stock_import_line")).containsExactly(2, 3, 4);
    }

    @Test
    void invalidLinesAreSkippedAndRecorded() throws Exception {
        var job = jobLauncher.launchJob(parameters(HEADER + "PHONE;0;A\nNOPE;1;A\n#PHONE;x\nPHONE;1;A\n"));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(job.getStepExecutions().iterator().next().getSkipCount()).isEqualTo(3);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 11);
        assertThat(lineNumbers("stock_import_error")).containsExactly(2, 3, 4);
        assertThat(jdbc.sql("SELECT product_id FROM stock_import_error WHERE line_number = 3")
                .query(String.class).single()).isEqualTo("NOPE");
        assertThat(jdbc.sql("SELECT raw_line FROM stock_import_error WHERE line_number = 4")
                .query(String.class).single()).isEqualTo("#PHONE;x");
    }

    @Test
    void lineWithNullCharactersIsSkippedAndRecordedWithoutThem() throws Exception {
        var job = jobLauncher.launchJob(parameters(HEADER + "PHONE;1;A\0\n"));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(jdbc.sql("SELECT raw_line FROM stock_import_error").query(String.class).single())
                .isEqualTo("PHONE;1;A");
    }

    @Test
    void moreErrorsThanTheSkipLimitFailTheJob() throws Exception {
        var job = jobLauncher.launchJob(parameters(HEADER + "PHONE;0;A\nPHONE;0;A\nPHONE;0;A\nPHONE;0;A\nPHONE;1;A\n"));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 10);
    }

    @Test
    void restartResumesFromTheLastCommittedChunk() throws Exception {
        var csv = HEADER + "PHONE;1;A\nPHONE;2;A\nPHONE;3;A\nMOUSE;4;A\nPHONE;5;A\n";
        doThrow(new IllegalStateException("fallo forzado")).when(restockService).restock("MOUSE", 4);

        assertThat(jobLauncher.launchJob(parameters(csv)).getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(lineNumbers("stock_import_line")).as("solo el primer chunk").containsExactly(2, 3);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 13);

        reset(restockService);
        var restarted = jobLauncher.launchJob(parameters(csv));

        assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(restarted.getStepExecutions().iterator().next().getReadCount()).as("no relee el primer chunk").isEqualTo(3);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 21).containsEntry("MOUSE", 14);
        assertThat(lineNumbers("stock_import_line")).containsExactly(2, 3, 4, 5, 6);
    }

    @Test
    void headerOnlyFileCompletesWithoutChanges() throws Exception {
        var job = jobLauncher.launchJob(parameters(HEADER));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(job.getStepExecutions().iterator().next().getReadCount()).isZero();
        assertThat(inventory.currentStock()).containsEntry("PHONE", 10);
    }

    @Test
    void completedDateCannotRunAgain() throws Exception {
        var csv = HEADER + "PHONE;1;A\n";
        jobLauncher.launchJob(parameters(csv));

        assertThatThrownBy(() -> jobLauncher.launchJob(parameters(csv))).isInstanceOf(JobInstanceAlreadyCompleteException.class);

        assertThat(inventory.currentStock()).containsEntry("PHONE", 11);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "PHONE;1;A\n"})
    void emptyFileOrMissingHeaderFailsTheJob(String csv) throws Exception {
        assertThat(jobLauncher.launchJob(parameters(csv)).getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 10);
    }

    @Test
    void lineAlreadyAppliedIsNotAppliedAgain() throws Exception {
        jdbc.sql("""
                INSERT INTO stock_import_line (process_date, line_number, product_id, quantity, supplier_ref)
                VALUES (?, 2, 'PHONE', 1, 'A')""").param(DATE).update();

        jobLauncher.launchJob(parameters(HEADER + "PHONE;1;A\nPHONE;2;A\n"));

        assertThat(inventory.currentStock()).containsEntry("PHONE", 12);
    }

    /** Lo que haría un consumidor de Kafka: reservar 4 unidades mientras el chunk está a medias. */
    private void reserveFourPhonesInAnotherTransaction() {
        var otherTransaction = new TransactionTemplate(transactionManager);
        otherTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        otherTransaction.executeWithoutResult(tx -> jdbc.sql(
                "UPDATE product SET stock = stock - 4, version = version + 1 WHERE id = 'PHONE'").update());
    }

    @Test
    void changeBeforeRestockingIsNotAConflict() throws Exception {
        var attempts = new AtomicInteger();
        doAnswer(call -> {
            if (attempts.incrementAndGet() == 1) {
                reserveFourPhonesInAnotherTransaction();
            }
            return call.callRealMethod();
        }).when(restockService).restock("PHONE", 3);

        jobLauncher.launchJob(parameters(HEADER + "PHONE;3;A\n"));

        assertThat(attempts).as("el stock se lee justo antes de sumar, no al validar la línea").hasValue(1);
        assertThat(inventory.currentStock()).containsEntry("PHONE", 9);
    }

    @Test
    void chunkIsRetriedWhenAnotherTransactionChangesTheStock() throws Exception {
        var attempts = new AtomicInteger();
        doAnswer(call -> {
            call.callRealMethod();
            if (attempts.incrementAndGet() == 1) {
                reserveFourPhonesInAnotherTransaction();
            } else {
                // El reintento tiene la fila bloqueada: nadie puede volver a provocar un conflicto.
                assertThatThrownBy(this::reserveFourPhonesInAnotherTransaction)
                        .isInstanceOf(QueryTimeoutException.class);
            }
            return null;
        }).when(restockService).restock("PHONE", 3);

        var job = jobLauncher.launchJob(parameters(HEADER + "PHONE;3;A\n"));

        assertThat(job.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(attempts).hasValue(2);
        assertThat(inventory.currentStock()).as("10 - 4 + 3: no se pierde ninguno de los dos cambios")
                .containsEntry("PHONE", 9);
    }
}
