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
	}

	@Test void 일반_서버는_기존_팀_단추를_유지하고_운영_서버는_참가자만_포기할_수_있다() {
		ClientModGate.accept(HandshakePayload.current());
		ClientModGate.accept(new TeamLockPayload(false));
		assertEquals(MANAGE, current());
		ClientModGate.accept(new TeamLockPayload(true));
		assertEquals(LOCKED, current());
		ClientModGate.accept(new AbandonPayload(true));
		assertEquals(ABANDON, current());
		ClientModGate.accept(new AbandonPayload(false));
		assertEquals(LOCKED, current());
	}

	@Test void 참가_여부만_전송한다() {
		var state = new AbandonPayload(true);
		var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
		try {
			AbandonPayload.CODEC.encode(buffer, state);
			assertEquals(state, AbandonPayload.CODEC.decode(buffer));
			assertFalse(buffer.isReadable());
		} finally {
			buffer.release();
		}
	}
}
