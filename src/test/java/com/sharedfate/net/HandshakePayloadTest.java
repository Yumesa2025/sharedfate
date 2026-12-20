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
		assertEquals("이 서버는 SharedFate 모드가 필요합니다. 모드팩을 설치하세요. 필요한 판: 0.47.0-daepoong",
				ClientModGate.rejection(required, null));
	}

	@Test
	void 운영_모드_잠금은_악수로_받고_재접속_때_지운다() {
		boolean previous = OpsMode.enabled;
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			OpsMode.enabled = true;
			HandshakePayload.CODEC.encode(buffer, HandshakePayload.current());
			ClientModGate.accept(HandshakePayload.CODEC.decode(buffer));
			assertTrue(ClientModGate.active());
			assertTrue(ClientModGate.teamLocked());
			ClientModGate.resetClient();
			assertFalse(ClientModGate.active());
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
