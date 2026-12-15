package pl.jollycart;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

// Profil "test": baza H2 w pamięci, bez połączenia z prawdziwym MySQL.
@SpringBootTest
@ActiveProfiles("test")
class JollycartApplicationTests {

	@Test
	void contextLoads() {
	}

}
