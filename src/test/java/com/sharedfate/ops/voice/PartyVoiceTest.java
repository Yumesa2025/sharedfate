package com.sharedfate.ops.voice;

import static org.junit.jupiter.api.Assertions.*;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PartyVoiceTest {
	private final UUID first = UUID.randomUUID();
	private final UUID second = UUID.randomUUID();
	private final FakeGroups groups = new FakeGroups();
	private final boolean previous = OpsMode.enabled;
	private PartyVoice party;
	private Path config;

	@BeforeEach
	void setup(@TempDir Path dir) throws IOException {
		config = Files.writeString(dir.resolve("sharedfate-ops.json"), "{}");
		party = new PartyVoice(config, groups);
		OpsMode.enabled = true;
	}

	@AfterEach
	void restore() {
		OpsMode.enabled = previous;
	}

	@Test
	void normalEntrypointLoadsWithoutVoiceChat() throws Exception {
		assertThrows(ClassNotFoundException.class, () -> Class.forName("de.maxhenkel.voicechat.api.VoicechatPlugin"));
		try (var input = SharedFateMod.class.getResourceAsStream("SharedFateMod.class")) {
			for (var entry : ClassFile.of().parse(input.readAllBytes()).constantPool()) {
				if (entry instanceof Utf8Entry text) {
					String value = text.stringValue().replace('.', '/');
					assertFalse(value.contains("de/maxhenkel/voicechat/") || value.contains("sharedfate/ops/voice/"), value);
				}
			}
		}
	}

	@Test
	void onlyStartingMembersJoinOnConnectionAndReconnection() {
		groups.connected.add(first);
		party.connected(first);
		assertTrue(groups.joins.isEmpty());
		party.onRunStarted(null, "20261221-0930-a7f3", List.of(first, second));
		assertEquals("파티 20261221", groups.name);
		assertEquals(List.of(first), groups.joins);

		var outsider = UUID.randomUUID();
		groups.connected.addAll(Set.of(second, outsider));
		party.connected(outsider);
		party.connected(second);
		party.onRunEnded(null, "other", "cancelled");
		party.connected(first);
		assertEquals(List.of(first, second, first), groups.joins);
		party.onRunEnded(null, "20261221-0930-a7f3", "clear");
		assertEquals(Set.of(first, second), groups.removed);
		party.connected(second);
		assertEquals(3, groups.joins.size());
	}

	@Test
	void shortIdsAndFreshPasswords() {
		party.onRunStarted(null, "x", List.of(first));
		assertEquals("파티 x", groups.name);
		var password = groups.password;
		assertFalse(password.isBlank());
		party.onRunEnded(null, "x", "wipe");
		party.onRunStarted(null, "y", List.of(second));
		assertNotEquals(password, groups.password);
	}

	@Test
	void eitherSwitchDisablesGroups() throws IOException {
		OpsMode.enabled = false;
		party.onRunStarted(null, "x", List.of(first));
		assertNull(groups.name);
		OpsMode.enabled = true;
		Files.writeString(config, "{\"voiceGroups\":false}");
		party.onRunStarted(null, "y", List.of(first));
		party.connected(first);
		assertNull(groups.name);
		assertNull(groups.removed);
	}

	private static final class FakeGroups implements PartyVoice.Groups {
		final Set<UUID> connected = new HashSet<>();
		final List<UUID> joins = new ArrayList<>();
		String name;
		String password;
		Set<UUID> removed;

		public boolean create(String name, String password) {
			this.name = name;
			this.password = password;
			return true;
		}

		public void joinIfConnected(UUID member) {
			if (connected.contains(member)) joins.add(member);
		}

		public void remove(Set<UUID> members) {
			removed = members;
		}
	}
}
