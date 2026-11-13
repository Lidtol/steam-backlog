package io.github.lidtol.steambacklog;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"steam.api-key=test", "steam.cache-file=target/test-cache.json"})
class SteamBacklogApplicationTests {

	@Test
	void contextLoads() {
	}

}
