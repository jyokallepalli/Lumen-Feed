package io.jyothirmai.clearfeed.workflow;

import io.jyothirmai.clearfeed.TestInfrastructure;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The same rules as the in-memory store, against real PostgreSQL (including several workers at once). */
// The same annotations as the other Spring tests, so they all share one application context (and one set of
// containers); a different set would start a second Kafka on the same fixed port.
@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class JdbcRunStoreTest extends RunStoreContract {
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    private RunStore store;

    @BeforeEach
    void clean() {
        // only the test workflows: the application's own pipeline runs share this table
        jdbc.sql("DELETE FROM workflow_runs WHERE workflow IN ('w', 'other', 'many')").update();
        store = new JdbcRunStore(jdbc, new TransactionTemplate(transactions));
    }

    @Override
    protected RunStore store() {
        return store;
    }
}
