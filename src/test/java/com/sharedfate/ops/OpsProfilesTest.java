package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OpsProfilesTest {
	@TempDir Path root;
	final UUID id = UUID.randomUUID();
	Path file;
	OpsProfiles profiles;

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@BeforeEach void setup() {
		file = root.resolve("profiles.json");
		profiles = new OpsProfiles(file);
	}

	void write(String entry) throws Exception {
		Files.writeString(file, """
				{"schema_version":1,"players":{"%s":%s}}
				""".formatted(id, entry));
		profiles.reload(true);
	}

	@Test void titleAndNickname() throws Exception {
		write("""
				{"name":"Kairen_Y","nickname":"대굴","title":{"text":"대풍","color":"#8FE1BB"}}
				""");
		var name = profiles.display(id, "Steve");
		assertEquals("<대풍> 대굴", name.getString());
		assertEquals(0x8FE1BB, name.getStyle().getColor().getValue());
		assertEquals(0xFFFFFF, name.getSiblings().getFirst().getStyle().getColor().getValue());
	}

	@Test void missingFile() {
		profiles.reload(true);
		assertNull(profiles.display(id, "Steve"));
	}

	@Test void invalidReplacementsClearOldName() throws Exception {
		for (String bad : new String[]{"{", "{\"schema_version\":2,\"players\":{}}", "null"}) {
			write("{\"nickname\":\"대굴\"}");
			Files.writeString(file, bad);
			profiles.reload(true);
			assertNull(profiles.display(id, "Steve"));
		}
	}

	@Test void missingPlayer() throws Exception {
		write("{}");
		assertNull(profiles.display(UUID.randomUUID(), "Steve"));
	}

	@Test void fallbackWithoutTitle() throws Exception {
		write("{\"name\":\"Kai\",\"nickname\":null}");
		assertEquals("Kai", profiles.display(id, "Steve").getString());
		write("{\"nickname\":\" \"}");
		assertEquals("Steve", profiles.display(id, "Steve").getString());
	}

	@Test void badColor() throws Exception {
		write("{\"title\":{\"text\":\"대풍\",\"color\":\"#00ZZ00\"}}");
		assertEquals(0xFFFFFF, profiles.display(id, "Steve").getStyle().getColor().getValue());
	}

	@Test void pollAndForceReload() throws Exception {
		write("{\"nickname\":\"A\"}");
		var time = Files.getLastModifiedTime(file);
		Files.writeString(file, Files.readString(file).replace("A\"", "B\""));
		Files.setLastModifiedTime(file, time);
		profiles.reload(false);
		assertEquals("A", profiles.display(id, "Steve").getString());
		Files.setLastModifiedTime(file, FileTime.fromMillis(time.toMillis() + 5000));
		profiles.reload(false);
		assertEquals("B", profiles.display(id, "Steve").getString());
		Files.delete(file);
		profiles.reload(false);
		assertNull(profiles.display(id, "Steve"));
	}
}
