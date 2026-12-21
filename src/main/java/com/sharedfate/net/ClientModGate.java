package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.inventory.ExpandedInventoryManager;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

public final class ClientModGate {
	private static final PacketContext.Key<String> VERSION = PacketContext.key(SharedFateMod.id("client_version"));
	private static volatile Thread clientThread;
	private static volatile boolean active;
	private static volatile boolean teamLocked, participant;

	/** 월드 인자가 없는 음식·장비·속성 계산에서 통합 서버 스레드와 구별한다. */
	public static void setClientThread(@Nullable Thread thread) {
		clientThread = thread;
	}

	public static boolean enabledOnCurrentThread() {
		return active || Thread.currentThread() != clientThread;
	}

	private ClientModGate() {
	}

	public static void resetClient() {
		active = false;
		teamLocked = false;
		participant = false;
		ExpandedInventoryManager.clearNegotiatedClientLayout();
	}

	public static void accept(HandshakePayload payload) {
		ExpandedInventoryManager.applyNegotiatedClientLayout(payload.inventoryLayout());
		active = true;
	}

	public static void accept(TeamLockPayload payload) {
		if (active) teamLocked = payload.teamLocked();
	}

	public static void accept(AbandonPayload payload) {
		if (active) participant = payload.participant();
	}

	public static boolean participant() {
		return teamLocked() && participant;
	}

	public static boolean active() {
		return active;
	}

	public static boolean teamLocked() {
		return active && teamLocked;
	}

	/** 통합 서버의 메뉴도 같은 클래스를 쓰므로 논리 클라이언트에만 악수를 요구한다. */
	public static boolean enabledFor(Player player) {
		if (player instanceof net.minecraft.server.level.ServerPlayer && OpsMode.isObserver(player.getUUID())) return false;
		return player == null || player.level() == null || !player.level().isClientSide() || active();
	}

	static String missingMod(String required, boolean ops) {
		return ops ? "이 서버는 SharedFate 모드가 필요합니다. 모드팩을 설치하세요. 필요한 판: " + required
				: "이 서버는 SharedFate 모드가 필요합니다.\n클라이언트에 모드를 설치한 뒤 다시 접속해 주세요.";
	}

	static String legacyRejection(String required) {
		return updateMessage(required, "구판(0.46 이하)");
	}

	static @Nullable String rejection(String required, @Nullable String actual) {
		return required.equals(actual) ? null
				: updateMessage(required, actual == null || actual.isEmpty() ? "응답 없음" : actual);
	}

	private static String updateMessage(String required, String actual) {
		return "모드팩을 갱신하세요. 필요한 SharedFate 판: " + required + " / 지금 판: " + actual;
	}

	private static void sendHandshake(ServerConfigurationPacketListenerImpl handler) {
		ServerConfigurationNetworking.send(handler, HandshakePayload.current());
		if (ServerConfigurationNetworking.canSend(handler, TeamLockPayload.TYPE)) {
			ServerConfigurationNetworking.send(handler, TeamLockPayload.current());
		}
	}

	public static void register() {
		ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
			handler.getPacketContext().set(VERSION, null);
			if (OpsMode.isObserver(handler.getOwner().id())) return;
			String required = ClientVersionRegistry.serverModVersion();
			if (!ServerConfigurationNetworking.canSend(handler, HandshakePayload.TYPE)) {
				if (OpsMode.requireExactVersion || SharedFateMod.config.requireClientMod
						|| SharedFateMod.config.mainInventoryRows == 6) {
					handler.disconnect(Component.literal(missingMod(required, OpsMode.enabled)));
				}
				return;
			}
			if (!ServerConfigurationNetworking.canSend(handler, ClientVersionPayload.TYPE)) {
				if (OpsMode.requireExactVersion) {
					handler.disconnect(Component.literal(legacyRejection(required)));
				} else {
					sendHandshake(handler);
				}
				return;
			}
			handler.addTask(new VersionTask(handler, required, OpsMode.requireExactVersion));
		});
		// 설정 도중 끊긴 접속이 같은 UUID로 플레이 중인 사람의 판을 덮어쓰지 않도록 한다.
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			String display = handler.getPacketContext().get(VERSION);
			if (display != null) {
				ClientVersionRegistry.remember(handler.player.getUUID(), display);
				SharedFateMod.LOGGER.info("[CLIENT] {} — sharedfate {}", handler.player.getPlainTextName(), display);
			}
		});
	}

	/** 판이 다르면 규약 번호를 검사하기 전에 서버의 안내 문구로 끊는다. */
	private static final class VersionTask implements ConfigurationTask {
		private static final Type TYPE = new Type("sharedfate:client_version");
		private final ServerConfigurationPacketListenerImpl handler;
		private final String required;
		private final boolean exact;
		private int ticks;
		private boolean finished;

		VersionTask(ServerConfigurationPacketListenerImpl handler, String required, boolean exact) {
			this.handler = handler;
			this.required = required;
			this.exact = exact;
		}

		@Override
		public Type type() {
			return TYPE;
		}

		@Override
		public void start(Consumer<Packet<?>> sender) {
			ServerConfigurationNetworking.registerReceiver(handler, ClientVersionPayload.TYPE,
					(payload, context) -> context.server().execute(() -> finish(payload.version())));
			sender.accept(ServerConfigurationNetworking.createClientboundPacket(new ClientVersionPayload(required)));
		}

		@Override
		public boolean tick() {
			if (++ticks == 200) finish(null);
			return false;
		}

		private void finish(@Nullable String version) {
			if (finished || !handler.isAcceptingMessages()) return;
			finished = true;
			String reason = exact ? rejection(required, version) : null;
			if (reason != null) {
				handler.disconnect(Component.literal(reason));
				return;
			}
			if (version != null) {
				handler.getPacketContext().set(VERSION, SharedFateNetworking.sanitizeVersion(version));
			}
			sendHandshake(handler);
			handler.completeTask(TYPE);
		}
	}
}
