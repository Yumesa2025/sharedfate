package com.sharedfate.ops;

import java.util.*;
import com.sharedfate.TestBootstrap;
import net.minecraft.network.chat.*;
import net.minecraft.ChatFormatting;
import static com.sharedfate.ops.OpsServer.AbandonAction.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.sharedfate.ops.OpsAbandonVote.Change.*;

class OpsAbandonVoteTest {
	final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
	final OpsAbandonVote vote = new OpsAbandonVote();
	final OpsRun run = new OpsRun(new OpsFiles.Assignment("abc", 0, List.of(a,b,c), OpsOptions.defaults(32).withRerollCount(7)), 12, 0);

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	final Map<UUID,List<Component>> messages = new HashMap<>();

	void send(UUID id, Component message) {
		messages.computeIfAbsent(id, key -> new ArrayList<>()).add(message);
	}

	OpsAbandonVote.Change command(UUID id, OpsServer.AbandonAction action, long now, UUID... online) {
		return vote.command(id, id.equals(a) ? "A" : "B", action, List.of(online), now, this::send);
	}

	void button(Component text, String action, ChatFormatting color) {
		var style = text.getStyle();
		assertEquals(new ClickEvent.RunCommand("/shareteam abandon " + action), style.getClickEvent());
		assertInstanceOf(HoverEvent.ShowText.class, style.getHoverEvent());
		assertEquals(TextColor.fromLegacyFormat(color), style.getColor());
	}

	@Test void majorityAndSolo() {
		assertArrayEquals(new int[]{1,2,2,3}, java.util.stream.IntStream.rangeClosed(1,4)
				.map(OpsAbandonVote::needed).toArray());
		assertEquals(PROMPTED, command(a, ASK, 0, a, b));
		assertFalse(vote.active());
		assertEquals(Set.of(a), messages.keySet());
		button(messages.get(a).getFirst().getSiblings().getFirst(), "confirm", ChatFormatting.RED);
		assertEquals(PASSED, command(a, CONFIRM, 1, a));
		assertTrue(messages.get(a).getLast().getString().contains("가결"));
	}

	@Test void repeatWithinThirtySecondsConfirmsOnlyForSamePlayer() {
		assertEquals(PROMPTED, command(a, ASK, 0, a,b));
		assertEquals(PROMPTED, command(b, ASK, 1, a,b));
		assertEquals(PROMPTED, command(a, ASK, 30000, a,b));
		assertEquals(UPDATED, command(a, ASK, 30001, a,b));
		assertEquals(REJECTED, command(b, NO, 30002, a,b));
		assertEquals(PROMPTED, command(a, ASK, 30003, a));
		vote.leave(a);
		assertEquals(PROMPTED, command(a, ASK, 30004, a));
		assertEquals(PASSED, command(a, ASK, 60003, a));
	}

	@Test void expiredConfirmationPromptsAgainEvenWhenSolo() {
		assertEquals(PROMPTED, command(a, ASK, 0, a));
		assertEquals(PROMPTED, command(a, CONFIRM, 30000, a));
		assertFalse(vote.active());
		assertEquals(2, messages.get(a).size());
		button(messages.get(a).getLast().getSiblings().getFirst(), "confirm", ChatFormatting.RED);
		assertEquals(PASSED, command(a, CONFIRM, 59999, a));
	}

	@Test void confirmationBelongsToThePromptedPlayer() {
		assertEquals(PROMPTED, command(a, ASK, 0, a,b));
		assertEquals(PROMPTED, command(b, CONFIRM, 1, a,b));
		assertFalse(vote.active());
		assertEquals(1, messages.get(b).size());
		assertEquals(UPDATED, command(a, CONFIRM, 29999, a,b));
		assertEquals(a, vote.proposer());
	}

	private OpsAbandonVote.Change propose(UUID player, long now, UUID... online) {
		assertEquals(PROMPTED, command(player, ASK, now, online));
		messages.clear();
		return command(player, CONFIRM, now, online);
	}

	@Test void twoNeedBothAndCanRetryImmediately() {
		assertEquals(UPDATED, propose(a, 0, a,b));
		assertEquals(Set.of(a,b), messages.keySet());
		var notice = messages.get(b).getFirst();
		assertTrue(notice.getString().contains("찬성 1/2 · 30초"));
		button(notice.getSiblings().getFirst(), "yes", ChatFormatting.RED);
		assertTrue(notice.getString().contains("/포기 반대"));
		button(notice.getSiblings().get(2), "no", ChatFormatting.GRAY);
		assertEquals(REJECTED, command(b, NO, 10, a,b,c));
		assertEquals(Set.of(a,b), messages.keySet());
		assertTrue(messages.get(a).get(1).getString().contains("B님 반대 · 찬성 1/2"));
		assertTrue(messages.get(a).getLast().getString().contains("부결"));
		assertEquals(UPDATED, propose(b, 10, a,b));
		assertEquals(PASSED, command(a, YES, 12, a,b));
	}

	@Test void activeAskAndConfirmSupport() {
		for (var action : List.of(ASK, CONFIRM)) {
			assertEquals(UPDATED, propose(a, 0, a,b,c));
			assertEquals(PASSED, command(b, action, 1, a,b,c));
			assertEquals(List.of(a,b), vote.result().yes());
			vote.close();
		}
	}

	@Test void outsidersDuplicatesTimeoutAndEnd() {
		assertEquals(IGNORED, command(c, CONFIRM, 0, a,b));
		assertEquals(IGNORED, command(a, YES, 0, a,b));
		propose(a, 0, a,b);
		assertEquals(IGNORED, command(c, YES, 1, a,b,c));
		assertEquals(IGNORED, command(a, NO, 1, a,b));
		assertEquals(IGNORED, command(b, YES, 30000, a,b));
		assertFalse(vote.active());
		assertTrue(messages.get(a).getLast().getString().contains("부결"));
		propose(b, 90000, a,b);
		vote.close();
		assertEquals(IGNORED, command(a, YES, 90001, a,b));
	}

	@Test void departureRemovesBallotButKeepsThreshold() {
		propose(a, 0, a,b,c);
		vote.leave(a);
		assertEquals(UPDATED, command(b, YES, 1, b,c));
		messages.clear();
		vote.rejoin(a, 5000, this::send);
		vote.rejoin(UUID.randomUUID(), 5000, this::send);
		assertEquals(Set.of(a), messages.keySet());
		assertTrue(messages.get(a).getFirst().getString().contains("찬성 1/2 · 25초"));
		messages.clear();
		vote.tick(19999, this::send);
		assertTrue(messages.isEmpty());
		vote.tick(20000, this::send);
		vote.tick(29999, this::send);
		assertEquals(Set.of(a,c), messages.keySet());
		assertEquals(1, messages.get(c).size());
		assertEquals(REJECTED, vote.tick(30000, this::send));
	}

	@Test void onlyConnectedStartersWhileRunning() {
		assertFalse(OpsServer.canAbandon(run, a));
		run.start(Map.of(a,"A",b,"B"), 1);
		assertTrue(OpsServer.canAbandon(run, a));
		assertFalse(OpsServer.canAbandon(run, c));
		run.depart(a, 2);
		assertFalse(OpsServer.canAbandon(run, a));
		run.finish("fate1","v","wipe",3,null,0,1L,List.of());
		assertFalse(OpsServer.canAbandon(run, b));
	}

	@Test void checkpointKeepsVoteAndTransferDecision() {
		run.start(Map.of(a,"A",b,"B",c,"C"), 1);
		run.combat(a, 8.5, true);
		run.rerollsUsed = 2;
		propose(a, 0, a,b,c);
		command(c, NO, 1, a,b,c);
		assertEquals(PASSED, command(b, YES, 2, a,b,c));
		run.finish("fate1","v","abandoned",3,new OpsRun.End(a,null),0,1L,List.of(),false,vote.result());
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run),OpsRun.class).result;
		assertEquals(run.result, restored);
		assertEquals(1, restored.schema_version());
		assertEquals(1, OpsRun.status(run, true, "fate1", "v", 3, true, OpsOptions.table(OpsOptions.defaults(32))).schema_version());
		assertEquals(new OpsRun.Abandon("vote",a,List.of(a,b),List.of(c),2,3), restored.abandon());
		assertEquals(8, restored.options().size());
		assertEquals(32, restored.options().get("max_health").getAsInt());
		assertEquals(7, restored.options().get("reroll_count").getAsInt());
		assertEquals(2, restored.rerolls_used());
		var player = restored.per_player().getFirst();
		assertEquals(a, player.uuid());
		assertEquals(8.5, player.damage_dealt());
		assertEquals(1, player.mob_kills());
		assertFalse(player.died());
		assertNull(player.died_at());
		assertFalse(restored.counted());
		assertTrue(restored.returnPlayers());
		assertEquals(2L,restored.duration_ms());
	}

	@Test void offlineAndOtherResults() {
		run.start(Map.of(a,"A"),1);
		run.finish("fate1","v","abandoned",2,null,0,1L,List.of());
		assertFalse(run.result.returnPlayers());
		assertEquals(new OpsRun.Abandon("offline",null,List.of(),List.of(),null,null), run.result.abandon());
		run.result = null;
		run.finish("fate1","v","wipe",2,null,0,1L,List.of());
		assertTrue(OpsConfig.JSON.toJsonTree(run.result).getAsJsonObject().get("abandon").isJsonNull());
	}
}
