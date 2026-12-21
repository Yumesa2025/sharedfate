package com.sharedfate.client;

import com.sharedfate.TestBootstrap;
import com.sharedfate.net.ClientModGate;
import com.sharedfate.net.HandshakePayload;
import com.sharedfate.net.SharedFateNetworking;
import com.sharedfate.net.TeamLockPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayJoinTest {
	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@AfterEach void reset() { ClientModGate.resetClient(); }

	private void handshake() {
		ClientModGate.accept(new HandshakePayload(SharedFateNetworking.PROTOCOL_VERSION, HandshakePayload.SIX_ROW_LAYOUT));
		ClientModGate.accept(new TeamLockPayload(true));
		assertTrue(ClientModGate.active());
		assertTrue(ClientModGate.teamLocked());
	}

	@Test void 악수한_동안만_Jade를_숨긴다() {
		ClientModGate.resetClient();
		assertFalse(SharedFateClient.hideJadeOverlay());
		handshake();
		assertTrue(SharedFateClient.hideJadeOverlay());
		SharedFateClient.resetConnection();
		assertFalse(SharedFateClient.hideJadeOverlay());
	}

	@Test void 설정을_재사용한_라이브_진입은_선택칸_채널이_없으면_초기화한다() {
		handshake();
		SharedFateClient.onPlayJoin(false);
		assertFalse(SharedFateClient.hideJadeOverlay());
		assertFalse(ClientModGate.active());
		assertFalse(ClientModGate.teamLocked());
	}

	@Test void 정상_접속은_악수와_잠금을_유지한다() {
		handshake();
		SharedFateClient.onPlayJoin(true);
		assertTrue(ClientModGate.active());
		assertTrue(ClientModGate.teamLocked());
	}

	@Test void 채널만으로는_기능을_켜지_않는다() {
		ClientModGate.resetClient();
		SharedFateClient.onPlayJoin(true);
		assertFalse(ClientModGate.active());
	}
}
