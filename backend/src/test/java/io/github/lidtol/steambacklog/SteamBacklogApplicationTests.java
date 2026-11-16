package io.github.lidtol.steambacklog;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"steam.api-key=test",
		"steam.cache-file=target/test-cache.json",
		// sin MySQL en los tests: H2 en memoria imitando a MySQL
		"spring.datasource.url=jdbc:h2:mem:context;MODE=MySQL;DB_CLOSE_DELAY=-1",
		"spring.datasource.username=sa",
		"spring.datasource.password="})
class SteamBacklogApplicationTests {

	@Test
	void contextLoads() {
	}

}
