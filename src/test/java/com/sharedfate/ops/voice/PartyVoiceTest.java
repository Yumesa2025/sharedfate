package com.sharedfate.ops.voice;

import static org.junit.jupiter.api.Assertions.*;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PartyVoiceTest {
	private final UUID first = UUID.randomUUID();
	private final UUID second = UUID.randomUUID();
	private final FakeGroups groups = new FakeGroups();
	private final boolean previous = OpsMode.enabled;
	private PartyVoice party;
	private boolean voiceGroups = true;

	@BeforeEach
	void setup() {
		party = new PartyVoice(() -> voiceGroups, groups);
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
	void connectionRetriesMissingGroupForWholeParty() {
		groups.ready = false;
		party.onRunStarted(null, "resume", List.of(first, second));
		groups.connected.addAll(Set.of(first, second));
		groups.ready = true;
		party.connected(first);
		assertEquals("파티 resume", groups.name);
		assertEquals(Set.of(first, second), Set.copyOf(groups.joins));
	}

	@Test
	void apiReadyRetriesOnceAndIgnoresEndedRuns() {
		groups.ready = false;
		party.onRunStarted(null, "old", List.of(first));
		party.onRunEnded(null, "old", "reset");
		assertNull(groups.removed);
		groups.ready = true;
		party.apiReady();
		assertNull(groups.name);

		groups.ready = false;
		party.onRunStarted(null, "new", List.of(second));
		groups.connected.add(second);
		groups.ready = true;
		party.apiReady();
		party.apiReady();
		assertEquals("파티 new", groups.name);
		assertEquals(List.of(second), groups.joins);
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
	void eitherSwitchDisablesGroups() {
		OpsMode.enabled = false;
		party.onRunStarted(null, "x", List.of(first));
		assertNull(groups.name);
		OpsMode.enabled = true;
		voiceGroups = false;
		party.onRunStarted(null, "y", List.of(first));
		party.connected(first);
		assertNull(groups.name);
		assertNull(groups.removed);
	}

	private static final class FakeGroups implements PartyVoice.Groups {
		final Set<UUID> connected = new HashSet<>();
		final List<UUID> joins = new ArrayList<>();
		boolean ready = true;
		String name;
		String password;
		Set<UUID> removed;

		public boolean create(String name, String password) {
			if (!ready) return false;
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
