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
		var name = profiles.tagName(id);
		assertEquals("<대풍> 대굴", name.getString());
		assertEquals(0x8FE1BB, name.getStyle().getColor().getValue());
		assertEquals(0xFFFFFF, name.getSiblings().getFirst().getStyle().getColor().getValue());
	}

	@Test void missingFile() {
		profiles.reload(true);
		assertNull(profiles.tagName(id));
	}

	@Test void brokenReplacementKeepsPreviousName() throws Exception {
		write("{\"nickname\":\"대굴\"}");
		for (String bad : new String[]{"{", "null", "{\"schema_version\":1,\"players\":[]}",
				"{\"schema_version\":1}", "{\"schema_version\":1,\"players\":null}"}) {
			Files.writeString(file, bad);
			profiles.reload(true);
			assertEquals("대굴", profiles.tagName(id).getString());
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
		assertNull(profiles.tagName(id));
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
		var tab = profile.nicknameOnly();
		assertEquals("대굴", tab.getString());
		assertNull(tab.getStyle().getColor());
		var bound = OpsNameTags.bind(profile, "Steve", original);
		var parts = bound.name().getSiblings();
		assertEquals(5, parts.size());
		assertTrue(bound.decorate(Component.literal("안녕")).getString().endsWith(" <대풍> 대굴: 안녕"));
		assertEquals(0x8FE1BB, parts.get(2).getStyle().getColor().getValue());
		assertEquals(0x123ABC, parts.get(3).getStyle().getColor().getValue());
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
		assertNull(profiles.tagName(UUID.randomUUID()));
	}

	@Test void missingNicknameRestoresVanillaNameAndTab() throws Exception {
		write("{\"nickname\":\"대풍\"}");
		var team = OpsNameTags.hidingTeam(id, "Steve", profiles.tagName(id));
		assertEquals(net.minecraft.world.scores.Team.Visibility.NEVER, team.getNameTagVisibility());
		assertTrue(team.getPlayers().contains("Steve"));
		for (String entry : new String[]{"{\"name\":\"Kai\",\"nickname\":null,\"title\":{\"text\":\"대풍\"}}",
				"{\"nickname\":\" \"}", "{}"}) {
			write(entry);
			assertNull(profiles.tagName(id));
			assertNull(profiles.lookup(id).nicknameOnly());
			assertNull(OpsNameTags.hidingTeam(id, "Steve", profiles.tagName(id)));
		}
	}

	@Test void missingNicknameKeepsOriginalChatNameAndTitle() throws Exception {
		write("""
				{"name":"Kai","nickname":null,"title":{"text":"대풍"},"chat_color":"#123ABC"}
				""");
		var format = ChatTypeDecoration.withSender("<%s> %s");
		var original = new ChatType.Bound(Holder.direct(new ChatType(format, format)),
				Component.literal("Steve"), Optional.empty());
		var bound = OpsNameTags.bind(profiles.lookup(id), "Steve", original);
		assertTrue(bound.name().getString().endsWith(" <대풍> Steve: "));
		assertEquals(0x123ABC, bound.name().getSiblings().get(3).getStyle().getColor().getValue());
	}

	@Test void liveTagAppearanceAndRange() {
		assertEquals(0, OpsNameTags.BACKGROUND);
		assertEquals(net.minecraft.world.entity.Display.TextDisplay.FLAG_SHADOW, OpsNameTags.FLAGS);
		assertEquals(2, OpsNameTags.DURATION);
		assertEquals(2.07, OpsNameTags.tagPosition(new Vec3(1, 1.62, 3)).y, 1e-9);
		assertEquals(new Vec3(1, 1.45, 3), OpsNameTags.tagPosition(new Vec3(1, 1, 3)));
		assertTrue(OpsNameTags.inRange(576));
		assertFalse(OpsNameTags.inRange(576.01));
	}

	@Test void badColor() throws Exception {
		write("{\"nickname\":\"Kai\",\"title\":{\"text\":\"대풍\",\"color\":\"#00ZZ00\"}}");
		assertEquals(0xFFFFFF, profiles.tagName(id).getStyle().getColor().getValue());
	}

	@Test void pollAndForceReload() throws Exception {
		write("{\"nickname\":\"A\"}");
		var time = Files.getLastModifiedTime(file);
		Files.writeString(file, Files.readString(file).replace("A\"", "B\""));
		Files.setLastModifiedTime(file, time);
		profiles.reload(false);
		assertEquals("A", profiles.tagName(id).getString());
		Files.setLastModifiedTime(file, FileTime.fromMillis(time.toMillis() + 5000));
		profiles.reload(false);
		assertEquals("B", profiles.tagName(id).getString());
		Files.delete(file);
		profiles.reload(false);
		assertNull(profiles.tagName(id));
	}
}
