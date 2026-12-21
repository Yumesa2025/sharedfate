package com.sharedfate.client.team;

import com.sharedfate.TestBootstrap;
import com.sharedfate.net.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.*;
import static com.sharedfate.client.team.TeamScreen.TeamAction.*;
import static org.junit.jupiter.api.Assertions.*;

class AbandonScreenTest {
	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@AfterEach void reset() {
		ClientModGate.resetClient();
		AbandonVoteScreen.clear();
	}

	@Test void 일반_서버는_기존_팀_단추를_유지하고_운영_서버는_참가자만_포기할_수_있다() {
		ClientModGate.accept(HandshakePayload.current());
		ClientModGate.accept(new TeamLockPayload(false));
		assertEquals(MANAGE, current());
		ClientModGate.accept(new TeamLockPayload(true));
		assertEquals(LOCKED, current());
		AbandonVoteScreen.update(new AbandonPayload(true, 0, "", 0, 0, 0, false));
		assertEquals(ABANDON, current());
		AbandonVoteScreen.update(new AbandonPayload(false, 0, "", 0, 0, 0, false));
		assertEquals(LOCKED, current());
	}

	@Test void 같은_투표의_갱신은_닫은_창을_다시_열지_않는다() {
		var state = new AbandonPayload(true, 1, "제안자", 30000, 1, 2, true);
		var request = new AbandonPayload.Request(1, false);
		var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
		try {
			AbandonPayload.CODEC.encode(buffer, state);
			AbandonPayload.Request.CODEC.encode(buffer, request);
			assertEquals(state, AbandonPayload.CODEC.decode(buffer));
			assertEquals(request, AbandonPayload.Request.CODEC.decode(buffer));
			assertFalse(buffer.isReadable());
		} finally {
			buffer.release();
		}
		assertTrue(AbandonVoteScreen.update(state));
		assertFalse(AbandonVoteScreen.update(new AbandonPayload(true, 1, "제안자", 29000, 0, 2, true)));
		assertTrue(AbandonVoteScreen.update(new AbandonPayload(true, 2, "다른 제안자", 30000, 1, 2, true)));
	}
}
