package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.*;
import net.minecraft.world.phys.Vec3;
import java.util.Optional;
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

	@Test void brokenReplacementKeepsPreviousName() throws Exception {
		write("{\"nickname\":\"대굴\"}");
		for (String bad : new String[]{"{", "null", "{\"schema_version\":1,\"players\":[]}",
				"{\"schema_version\":1}", "{\"schema_version\":1,\"players\":null}"}) {
			Files.writeString(file, bad);
			profiles.reload(true);
			assertEquals("대굴", profiles.display(id, "Steve").getString());
		}
	}

	@Test void invalidEntryOnlyClearsItsOwnName() throws Exception {
		var other = UUID.randomUUID();
		var logs = new java.util.ArrayList<String>();
		profiles = new OpsProfiles(file, logs::add);
		write("{\"nickname\":\"A\"}");
		int revision = 0;
		for (String bad : new String[]{"null", "[]", "{\"nickname\":42}", "{\"title\":true}"}) {
			Files.writeString(file, """
					{"schema_version":1,"players":{"%s":%s,"%s":{"nickname":"B%d"}}}
					""".formatted(id, bad, other, ++revision));
			profiles.reload(true);
			assertNull(profiles.lookup(id));
			assertEquals("B" + revision, profiles.lookup(other).nickname());
		}
		assertEquals(1, logs.size());
		assertTrue(logs.getFirst().contains(id.toString()));
		write("{}");
		write("null");
		assertEquals(2, logs.size());
	}

	@Test void fileWarningRepeatsAfterRecovery() throws Exception {
		var logs = new java.util.ArrayList<String>();
		profiles = new OpsProfiles(file, logs::add);
		profiles.reload(true);
		profiles.reload(true);
		assertEquals(1, logs.size());
		write("{}");
		Files.delete(file);
		profiles.reload(true);
		assertEquals(2, logs.size());
	}

	@Test void missingSchemaClearsName() throws Exception {
		write("{\"nickname\":\"대굴\"}");
		Files.writeString(file, "{\"players\":{}}");
		profiles.reload(true);
		assertNull(profiles.lookup(id));
	}

	@Test void unsupportedSchemaClearsName() throws Exception {
		write("{\"nickname\":\"대굴\"}");
		Files.writeString(file, "{\"schema_version\":2,\"players\":{}}");
		profiles.reload(true);
		assertNull(profiles.display(id, "Steve"));
	}

	@Test void chatBindingAndTab() throws Exception {
		write("""
				{"nickname":"대굴","title":{"text":"대풍","color":"#8FE1BB"},"chat_color":"#123ABC"}
				""");
		var format = ChatTypeDecoration.withSender("<%s> %s");
		var original = new ChatType.Bound(Holder.direct(new ChatType(format, format)),
				Component.literal("Steve"), Optional.of(Component.literal("target")));
		assertSame(original, OpsNameTags.bind(null, "Steve", original));
		var profile = profiles.lookup(id);
		var tab = profile.name("Steve", false, 0xFFFFFF);
		assertEquals("대굴", tab.getString());
		assertEquals(0xFFFFFF, tab.getStyle().getColor().getValue());
		var bound = OpsNameTags.bind(profile, "Steve", original);
		assertEquals("<대풍> 대굴: 안녕", bound.decorate(Component.literal("안녕")).getString());
		assertEquals(0x8FE1BB, bound.name().getStyle().getColor().getValue());
		assertEquals(0x123ABC, bound.name().getSiblings().getFirst().getStyle().getColor().getValue());
		assertEquals(0xBCC6CD, bound.name().getSiblings().getLast().getStyle().getColor().getValue());
		assertEquals(original.targetName(), bound.targetName());
		assertSame(format, bound.chatType().value().narration());
		for (String entry : new String[]{"{}", "{\"chat_color\":\"bad\"}"}) {
			write(entry);
			assertEquals(0xFFFFFF, profiles.lookup(id).chatColor());
		}
	}

	@Test void tagMovementIncludesHeight() {
		var pos = new Vec3(1, 2, 3);
		assertTrue(OpsNameTags.moved(null, pos));
		assertFalse(OpsNameTags.moved(pos, pos));
		assertFalse(OpsNameTags.moved(pos, pos.add(0.001, 0, 0)));
		assertTrue(OpsNameTags.moved(pos, pos.add(0.02, 0, 0)));
		assertTrue(OpsNameTags.moved(pos, pos.add(0, -0.3, 0)));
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
