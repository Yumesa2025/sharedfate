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
	private static volatile HandshakePayload handshake;

	private ClientModGate() {
	}

	public static void resetClient() {
		handshake = null;
		ExpandedInventoryManager.clearNegotiatedClientLayout();
	}

	public static void accept(HandshakePayload payload) {
		ExpandedInventoryManager.applyNegotiatedClientLayout(payload.inventoryLayout());
		handshake = payload;
	}

	public static boolean active() {
		return handshake != null;
	}

	public static boolean teamLocked() {
		var current = handshake;
		return current != null && current.teamLocked();
	}

	/** 통합 서버의 메뉴도 같은 클래스를 쓰므로 논리 클라이언트에만 악수를 요구한다. */
	public static boolean enabledFor(Player player) {
		return player == null || player.level() == null || !player.level().isClientSide() || active();
	}

	static @Nullable String rejection(String required, @Nullable String actual) {
		if (actual == null || actual.isEmpty()) {
			return "이 서버는 SharedFate 모드가 필요합니다. 모드팩을 설치하세요. 필요한 판: " + required;
		}
		return required.equals(actual) ? null
				: "모드팩을 갱신하세요. 필요한 SharedFate 판: " + required + " / 지금 판: " + actual;
	}

	public static void register() {
		ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
			handler.getPacketContext().set(VERSION, null);
			String required = ClientVersionRegistry.serverModVersion();
			if (!ServerConfigurationNetworking.canSend(handler, HandshakePayload.TYPE)) {
				if (OpsMode.requireExactVersion || SharedFateMod.config.requireClientMod
						|| SharedFateMod.config.mainInventoryRows == 6) {
					handler.disconnect(Component.literal(rejection(required, null)));
				}
				return;
			}
			if (!ServerConfigurationNetworking.canSend(handler, ClientVersionPayload.TYPE)) {
				if (OpsMode.requireExactVersion) {
					handler.disconnect(Component.literal(rejection(required, null)));
				} else {
					ServerConfigurationNetworking.send(handler, HandshakePayload.current());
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
			ServerConfigurationNetworking.send(handler, HandshakePayload.current());
			handler.completeTask(TYPE);
		}
	}
}
