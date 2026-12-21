package com.sharedfate.ops;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.sharedfate.ops.OpsAbandonVote.Change.*;

class OpsAbandonVoteTest {
	final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
	final OpsAbandonVote vote = new OpsAbandonVote();
	final OpsRun run = new OpsRun(new OpsFiles.Assignment("abc", 0, List.of(a,b,c)), 12, 0);

	@Test void majorityAndSolo() {
		assertArrayEquals(new int[]{1,2,2,3}, java.util.stream.IntStream.rangeClosed(1,4)
				.map(OpsAbandonVote::needed).toArray());
		assertEquals(PASSED, vote.propose(a, List.of(a), 0));
	}

	@Test void twoNeedBothAndCanRetryImmediately() {
		var members = List.of(a,b);
		assertEquals(UPDATED, vote.propose(a, members, 0));
		assertEquals(REJECTED, vote.cast(b, vote.id(), false, 10));
		assertEquals(UPDATED, vote.propose(b, members, 10));
		assertEquals(IGNORED, vote.cast(a, vote.id()-1, true, 11));
		assertEquals(PASSED, vote.cast(a, vote.id(), true, 12));
	}

	@Test void outsidersDuplicatesTimeoutAndEnd() {
		var members = List.of(a,b);
		assertEquals(IGNORED, vote.propose(c, members, 0));
		vote.propose(a, members, 0);
		assertEquals(IGNORED, vote.propose(b, members, 1));
		assertEquals(IGNORED, vote.cast(c, vote.id(), true, 1));
		assertEquals(IGNORED, vote.cast(a, vote.id(), false, 1));
		assertEquals(REJECTED, vote.cast(b, vote.id(), true, 30000));
		vote.propose(b, members, 90000);
		vote.close();
		assertFalse(vote.active());
		assertEquals(IGNORED, vote.cast(a, vote.id(), true, 90001));
	}

	@Test void departureRemovesBallotButKeepsThreshold() {
		vote.propose(a, List.of(a,b,c), 0);
		vote.leave(a);
		assertEquals(UPDATED, vote.cast(b, vote.id(), true, 1));
		assertEquals(IGNORED, vote.expire(29999));
		assertEquals(REJECTED, vote.expire(30000));
	}

	@Test void checkpointKeepsVoteAndTransferDecision() {
		run.start(Map.of(a,"A",b,"B",c,"C"), 1);
		vote.propose(a, run.started, 0);
		vote.cast(c, vote.id(), false, 1);
		assertEquals(PASSED, vote.cast(b, vote.id(), true, 2));
		run.finish("fate1","v","abandoned",3,new OpsRun.End(a,null),0,1L,List.of(),false,vote.result());
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run),OpsRun.class).result;
		assertEquals(run.result, restored);
		assertEquals(1, restored.schema_version());
		assertEquals(1, OpsRun.status(run,true,"fate1","v",3).schema_version());
		assertEquals(new OpsRun.Abandon("vote",a,List.of(a,b),List.of(c),2,3), restored.abandon());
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
