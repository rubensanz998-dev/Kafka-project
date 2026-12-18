package com.ruben.shop.inventory.infrastructure.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.stereotype.Component;

@Component
class StockImportSummaryListener implements JobExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(StockImportSummaryListener.class);

    @Override
    public void afterJob(JobExecution job) {
        for (var step : job.getStepExecutions()) {
            log.info("Importación de stock {}: {} leídas, {} escritas, {} saltadas, estado {}",
                    job.getJobParameters().getLocalDate(StockImportJobConfig.PROCESS_DATE),
                    step.getReadCount(), step.getWriteCount(), step.getSkipCount(), job.getStatus());
        }
    }
}
