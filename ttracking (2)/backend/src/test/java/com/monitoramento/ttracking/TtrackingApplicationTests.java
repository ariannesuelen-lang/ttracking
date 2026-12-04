package com.monitoramento.ttracking;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"ttracking.mqtt.enabled=false",
		"spring.datasource.url=jdbc:h2:mem:ttracking-ctx;DB_CLOSE_DELAY=-1",
		"spring.jpa.hibernate.ddl-auto=create-drop"
})
class TtrackingApplicationTests {

	@Test
	void contextLoads() {
	}

}
