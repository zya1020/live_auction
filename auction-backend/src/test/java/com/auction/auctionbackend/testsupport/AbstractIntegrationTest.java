package com.auction.auctionbackend.testsupport;

import com.auction.auctionbackend.AuctionBackendApplication;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Base class for {@code @SpringBootTest} integration tests.
 *
 * <p>Loads the full application context against the running docker-compose MySQL/Redis
 * (see {@code application-test.yml}) on a random port, and imports the test-only
 * {@link RedissonConfig} so {@code RedissonClient} is available everywhere.</p>
 *
 * <p>Future tasks can swap the datasource to Testcontainers by adding a
 * {@code TestcontainersConfig} to the {@link Import @Import} list and adjusting the JDBC URL.</p>
 *
 * <p>Subclasses simply {@code @Autowired} what they need (JPA repositories, services,
 * {@code RedissonClient}, {@code TestRestTemplate}, ...).</p>
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(
    classes = AuctionBackendApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("test")
@Import({ RedissonConfig.class })
public abstract class AbstractIntegrationTest {
    // All @SpringBootTest integration tests inherit from this class.
}
