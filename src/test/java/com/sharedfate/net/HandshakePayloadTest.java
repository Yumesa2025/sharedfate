package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.inventory.ExpandedInventoryManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sharedfate.ops.OpsMode;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import static org.junit.jupiter.api.Assertions.*;

class HandshakePayloadTest {
	private SharedFateConfig previousConfig;

	@Test
	void 판은_공백까지_같아야_하며_거절_문구에_필요한_판을_넣는다() {
		String required = "0.47.0-daepoong";
		assertNull(ClientModGate.rejection(required, required));
		assertNotNull(ClientModGate.rejection(required, required + " "));
		assertEquals("모드팩을 갱신하세요. 필요한 SharedFate 판: 0.47.0-daepoong / 지금 판: 0.46.0-dev",
				ClientModGate.rejection(required, "0.46.0-dev"));
	}

	@Test
	void 악수_후_판_응답이_없으면_갱신을_안내한다() {
		String required = "0.47.0-daepoong";
		assertEquals("모드팩을 갱신하세요. 필요한 SharedFate 판: 0.47.0-daepoong / 지금 판: 응답 없음",
				ClientModGate.rejection(required, null));
	}

	@Test
	void 악수는_구판과_같이_규약과_배치_두_칸만_주고받는다() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			SharedFateMod.config.mainInventoryRows = 6;
			HandshakePayload.CODEC.encode(buffer, HandshakePayload.current());
			assertEquals(2, buffer.readableBytes());
			assertEquals(SharedFateNetworking.PROTOCOL_VERSION, buffer.readVarInt());
			assertEquals(1, buffer.readVarInt());
			buffer.writeVarInt(42).writeVarInt(0);
			var legacy = HandshakePayload.CODEC.decode(buffer);
			assertEquals(42, legacy.protocolVersion());
			assertEquals(0, legacy.inventoryLayout());
			assertFalse(buffer.isReadable());
		} finally {
			buffer.release();
		}
	}

	@Test
	void 악수_채널만_있으면_구판으로_안내한다() {
		assertEquals("모드팩을 갱신하세요. 필요한 SharedFate 판: 0.47.0-daepoong / 지금 판: 구판(0.46 이하)",
				ClientModGate.legacyRejection("0.47.0-daepoong"));
	}

	@Test
	void 모드_미설치_안내는_운영_모드에서만_판을_넣는다() {
		assertEquals("이 서버는 SharedFate 모드가 필요합니다. 모드팩을 설치하세요. 필요한 판: 0.47.0-daepoong",
				ClientModGate.missingMod("0.47.0-daepoong", true));
		assertEquals("이 서버는 SharedFate 모드가 필요합니다.\n클라이언트에 모드를 설치한 뒤 다시 접속해 주세요.",
				ClientModGate.missingMod("0.47.0-daepoong", false));
	}

	@Test
	void 운영_모드_잠금은_따로_받고_재접속_때_지운다() {
		boolean previous = OpsMode.enabled;
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			OpsMode.enabled = true;
			HandshakePayload.CODEC.encode(buffer, HandshakePayload.current());
			ClientModGate.accept(HandshakePayload.CODEC.decode(buffer));
			assertTrue(ClientModGate.active());
			assertFalse(ClientModGate.teamLocked());
			TeamLockPayload.CODEC.encode(buffer, TeamLockPayload.current());
			ClientModGate.accept(TeamLockPayload.CODEC.decode(buffer));
			assertTrue(ClientModGate.teamLocked());
			ClientModGate.resetClient();
			assertFalse(ClientModGate.active());
			assertFalse(ClientModGate.teamLocked());
			ClientModGate.accept(HandshakePayload.current());
			assertFalse(ClientModGate.teamLocked());
		} finally {
			buffer.release();
			ClientModGate.resetClient();
			OpsMode.enabled = previous;
		}
	}

	@BeforeEach
	void setUp() {
		previousConfig = SharedFateMod.config;
		SharedFateMod.config = new SharedFateConfig();
		SharedFateMod.config.mainInventoryRows = 3;
	}

	@AfterEach
	void tearDown() {
		ExpandedInventoryManager.clearNegotiatedClientLayout();
		SharedFateMod.config = previousConfig;
	}

	@Test
	void 일반_실행은_바닐라_메뉴_구성을_광고한다() {
		HandshakePayload payload = HandshakePayload.current();

		assertEquals(SharedFateNetworking.PROTOCOL_VERSION, payload.protocolVersion());
		assertEquals(HandshakePayload.THREE_ROW_LAYOUT, payload.inventoryLayout());
	}

	@Test
	void 여섯줄_설정은_확장_메뉴_구성을_광고한다() {
		SharedFateMod.config.mainInventoryRows = 6;

		HandshakePayload payload = HandshakePayload.current();

		assertEquals(HandshakePayload.SIX_ROW_LAYOUT, payload.inventoryLayout());
	}
}
