package com.sharedfate.ops.voice;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsEvents;
import com.sharedfate.ops.OpsMode;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

/** Simple Voice Chat 이 불러오는 선택 진입점. */
public final class PartyVoicePlugin implements VoicechatPlugin, PartyVoice.Groups {
	private final PartyVoice party = new PartyVoice(
			FabricLoader.getInstance().getConfigDir().resolve("sharedfate-ops.json"), this);
	private volatile VoicechatServerApi api;
	private Group group;

	@Override
	public String getPluginId() {
		return SharedFateMod.MOD_ID;
	}

	@Override
	public void initialize(VoicechatApi voicechat) {
		OpsEvents.register(party);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			party.reset();
			group = null;
			api = null;
		});
	}

	@Override
	public void registerEvents(EventRegistration events) {
		events.registerEvent(VoicechatServerStartedEvent.class, event -> api = event.getVoicechat());
		events.registerEvent(PlayerConnectedEvent.class, event -> {
			if (!OpsMode.enabled) return;
			if (event.getConnection().getPlayer().getPlayer() instanceof ServerPlayer player) {
				// 음성 연결은 서버 스레드 밖에서 올 수 있어 실행 시점에 접속을 다시 확인한다.
				player.level().getServer().execute(() -> party.connected(player.getUUID()));
			}
		});
	}

	@Override
	public boolean create(String name, String password) {
		if (api == null) {
			SharedFateMod.LOGGER.warn("음성 서버가 준비되지 않아 파티 음성 그룹을 만들지 못했습니다.");
			return false;
		}
		// 전원이 잠시 끊겨도 재접속할 수 있도록 종료 때까지 빈 그룹을 유지한다.
		group = api.groupBuilder().setName(name).setPassword(password)
				.setHidden(true).setPersistent(true).build();
		return true;
	}

	@Override
	public void joinIfConnected(UUID member) {
		var connection = api.getConnectionOf(member);
		if (connection != null && connection.isConnected() && !inParty(connection.getGroup())) {
			connection.setGroup(group);
		}
	}

	private boolean inParty(Group current) {
		return current != null && current.getId().equals(group.getId());
	}

	@Override
	public void remove(Set<UUID> members) {
		// API 는 비어 있는 영구 그룹만 삭제할 수 있다.
		for (UUID member : members) {
			var connection = api.getConnectionOf(member);
			if (connection != null && inParty(connection.getGroup())) connection.setGroup(null);
		}
		if (!api.removeGroup(group.getId())) {
			SharedFateMod.LOGGER.warn("파티 음성 그룹을 삭제하지 못했습니다: {}", group.getId());
		}
		group = null;
	}
}
