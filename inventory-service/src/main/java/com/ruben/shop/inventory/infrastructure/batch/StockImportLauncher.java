package com.ruben.shop.inventory.infrastructure.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecutionException;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDate;

/** Lanza stockImportJob: cada día con stock-import.cron, o al arrancar para la fecha de stock-import.run-date. */
@Component
class StockImportLauncher implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StockImportLauncher.class);

    private final JobLauncher jobLauncher;
    private final Job stockImportJob;
    private final String dir;
    private final String runDate;

    StockImportLauncher(JobLauncher jobLauncher, Job stockImportJob, @Value("${stock-import.dir}") String dir,
                        @Value("${stock-import.run-date}") String runDate) {
        this.jobLauncher = jobLauncher;
        this.stockImportJob = stockImportJob;
        this.dir = dir;
        this.runDate = runDate;
    }

    @Scheduled(cron = "${stock-import.cron}")
    void importToday() {
        launch(LocalDate.now());
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!runDate.isBlank()) {
            launch(LocalDate.parse(runDate.strip()));
        }
    }

    void launch(LocalDate processDate) {
        var parameters = new JobParametersBuilder()
                .addLocalDate(StockImportJobConfig.PROCESS_DATE, processDate)
                .addString(StockImportJobConfig.FILE, Path.of(dir, "restock-" + processDate + ".csv").toString(), false)
                .toJobParameters();
        try {
            jobLauncher.run(stockImportJob, parameters);
        } catch (JobExecutionException e) {
            // Fecha ya importada o ejecución en curso: no es un fallo del servicio, que debe seguir vivo.
            log.warn("Importación de stock {} no lanzada: {}", processDate, e.getMessage());
        }
    }
}
