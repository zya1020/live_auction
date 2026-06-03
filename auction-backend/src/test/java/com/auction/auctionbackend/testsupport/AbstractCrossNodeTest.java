package com.auction.auctionbackend.testsupport;

import com.auction.auctionbackend.AuctionBackendApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Base class for cross-node end-to-end tests (plan Task 6.4, design decision 11).
 *
 * <p>Boots <b>two</b> full Spring application contexts in the same JVM — one bound to
 * profile {@code ws-node1} on port {@value #NODE1_PORT}, the other bound to
 * {@code ws-node2} on port {@value #NODE2_PORT} — and exposes the live
 * {@link ConfigurableApplicationContext} references as protected fields so subclass
 * tests can wire WebSocket STOMP clients against both nodes simultaneously.</p>
 *
 * <p><b>Why not {@code @SpringBootTest} with two ports?</b> The Spring test
 * framework only supports a single context per test class. Spinning a second
 * context manually via {@link SpringApplication#run} is the simplest way to
 * materialise a second live HTTP + STOMP endpoint without docker-compose /
 * Testcontainers dependency choreography.</p>
 *
 * <p><b>Shared infrastructure.</b> Both contexts point at the same MySQL
 * {@code auction_test} database and the same Redis instance (the docker-compose
 * stack). This is by design — the test is verifying that an event written to
 * Redis Pub/Sub by node A is observed on the STOMP broker of node B.</p>
 *
 * <p><b>Lifecycle.</b> {@code @BeforeAll} boots both nodes; {@code @AfterAll}
 * closes them. The Spring context is started by {@code SpringApplication.run}
 * with the {@code test,ws-nodeN} profile and the assigned port passed as
 * command-line args (highest property-source precedence, so they override
 * the {@code server.port} default in {@code application.yml}).</p>
 *
 * <p><b>Why a separate base class and not {@code AbstractIntegrationTest}?</b>
 * {@code AbstractIntegrationTest} is a {@code @SpringBootTest}-driven class that
 * runs the Spring test framework's context management, but a cross-node test
 * needs <em>two</em> live contexts in parallel. The plan's intent is to start
 * both with raw {@code SpringApplication.run}, which is incompatible with
 * {@code @SpringBootTest}'s single-context assumption.</p>
 */
public abstract class AbstractCrossNodeTest {

    /** Port for the first node (profile {@code ws-node1}). */
    public static final int NODE1_PORT = 18081;
    /** Port for the second node (profile {@code ws-node2}). */
    public static final int NODE2_PORT = 18082;

    /** Live Spring context for the first node. Available after {@code @BeforeAll}. */
    protected static ConfigurableApplicationContext node1;
    /** Live Spring context for the second node. Available after {@code @BeforeAll}. */
    protected static ConfigurableApplicationContext node2;

    @BeforeAll
    static void startTwoNodes() {
        node1 = startNode("ws-node1", NODE1_PORT);
        node2 = startNode("ws-node2", NODE2_PORT);
    }

    @AfterAll
    static void stopTwoNodes() {
        // Close in reverse order. Guarded so a partial start still shuts down
        // whatever did come up — otherwise the Spring JVM would leak contexts.
        if (node2 != null) {
            try {
                node2.close();
            } catch (RuntimeException ignored) {
                // best-effort
            }
            node2 = null;
        }
        if (node1 != null) {
            try {
                node1.close();
            } catch (RuntimeException ignored) {
                // best-effort
            }
            node1 = null;
        }
    }

    /**
     * Management port is offset by {@value #MANAGEMENT_PORT_OFFSET} from the
     * main port so that node1 (main 18081 → mgmt 19081) does not collide with
     * node2 (main 18082 → mgmt 19082). A simple +1 offset would make
     * node1.mgmt=18082 collide with node2.main=18082, so we jump by 1000
     * into a separate range.
     */
    private static final int MANAGEMENT_PORT_OFFSET = 1000;

    private static ConfigurableApplicationContext startNode(String profile, int port) {
        // Command-line args have the highest property-source precedence — they
        // override application.yml and application-{profile}.yml. We use them
        // (instead of SpringApplication.setDefaultProperties, which is at a
        // lower precedence and would be silently overridden by the
        // `server.port: 8080` default in application.yml) so both nodes bind
        // their assigned port deterministically.
        //
        // test profile = application-test.yml (docker MySQL/Redis);
        // ws-nodeN profile = application-ws-nodeN.yml (node id).
        //
        // Flyway is happy to share the schema (no-op after V5 has run once), so
        // we don't disable it — leaving it on mirrors production wiring and
        // catches schema drift early.
        int managementPort = port + MANAGEMENT_PORT_OFFSET;
        String[] args = new String[] {
            "--server.port=" + port,
            // Offset the management port so each context can expose
            // /actuator/health on a unique port. A small offset (e.g. +1)
            // would cause node1.mgmt to collide with node2.main, so we jump
            // into a separate port range.
            "--management.server.port=" + managementPort,
            "--spring.profiles.active=test," + profile,
            // Disable JMX on both contexts — both would otherwise try to
            // publish under the same default JMX domain, which on a shared
            // CI agent would either fail or print a noisy warning.
            "--spring.jmx.enabled=false"
        };
        return SpringApplication.run(AuctionBackendApplication.class, args);
    }
}
