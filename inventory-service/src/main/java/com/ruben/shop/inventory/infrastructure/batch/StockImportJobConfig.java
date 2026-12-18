package com.ruben.shop.inventory.infrastructure.batch;

import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.StepExecutionListener;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.batch.item.file.LineMapper;
import org.springframework.batch.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.item.file.transform.DelimitedLineTokenizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * stockImportJob: un step que lee el CSV de reposiciones por chunks y las aplica al stock.
 * Sin {@code @EnableBatchProcessing}: desactivaría la autoconfiguración de Spring Boot 3.
 */
@Configuration
class StockImportJobConfig {

    static final String PROCESS_DATE = "processDate";
    static final String FILE = "file";
    private static final String HEADER = "productId;quantity;supplierRef";

    @Bean
    Job stockImportJob(JobRepository jobRepository, Step stockImportStep, StockImportSummaryListener summary) {
        return new JobBuilder("stockImportJob", jobRepository)
                .listener(summary)
                .start(stockImportStep)
                .build();
    }

    @Bean
    Step stockImportStep(JobRepository jobRepository, PlatformTransactionManager transactionManager,
                         FlatFileItemReader<StockLine> stockLineReader, StockLineProcessor processor,
                         StockLineWriter writer, StockImportSkipListener skipListener,
                         @Value("${stock-import.chunk-size}") int chunkSize,
                         @Value("${stock-import.skip-limit}") int skipLimit) {
        return new StepBuilder("stockImportStep", jobRepository)
                .<StockLine, StockLine>chunk(chunkSize, transactionManager)
                .reader(stockLineReader)
                .processor(processor)
                .writer(writer)
                .faultTolerant()
                .skip(InvalidStockLineException.class)
                .skip(FlatFileParseException.class)
                .skipLimit(skipLimit)
                // Los consumidores de Kafka modifican el mismo stock: se repite el chunk con datos frescos.
                .retry(OptimisticLockingFailureException.class)
                .retryLimit(3)
                .listener(skipListener)
                .listener(headerCheck())
                .build();
    }

    @Bean
    @StepScope
    FlatFileItemReader<StockLine> stockLineReader(@Value("#{jobParameters['" + FILE + "']}") String file) {
        return new FlatFileItemReaderBuilder<StockLine>()
                .name("stockLineReader")
                .resource(new FileSystemResource(file))
                .linesToSkip(1)
                .comments()   // por defecto las líneas con # se ignoran sin dejar rastro
                .lineMapper(lineMapper())
                .build();
    }

    private static LineMapper<StockLine> lineMapper() {
        var tokenizer = new DelimitedLineTokenizer(";");
        tokenizer.setNames(HEADER.split(";"));
        return (line, lineNumber) -> {
            if (line.indexOf('\0') >= 0) {
                // PostgreSQL no admite el carácter nulo en texto: más adelante tumbaría el job en vez de saltar la línea.
                throw new IllegalArgumentException("contiene caracteres nulos");
            }
            var fields = tokenizer.tokenize(line);
            return new StockLine(lineNumber, fields.readString(0), fields.readInt(1), fields.readString(2));
        };
    }

    /**
     * Un fichero vacío o sin cabecera hace fallar el job. Si no, la fecha quedaría COMPLETED sin importar nada
     * (o perdiendo la primera línea) y ya no se podría relanzar.
     */
    private static StepExecutionListener headerCheck() {
        return new StepExecutionListener() {
            @Override
            public void beforeStep(StepExecution step) {
                var file = Path.of(step.getJobParameters().getString(FILE));
                try (var reader = Files.newBufferedReader(file)) {
                    var header = reader.readLine();
                    if (header == null || !HEADER.equals(header.strip())) {
                        throw new IllegalStateException("El fichero " + file + " no empieza por la cabecera " + HEADER);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("No se puede leer el fichero " + file, e);
                }
            }
        };
    }
}
