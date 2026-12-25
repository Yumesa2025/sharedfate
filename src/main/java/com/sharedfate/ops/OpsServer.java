package com.sharedfate.ops;

import com.sharedfate.SharedFateMod;
import com.sharedfate.net.ClientVersionRegistry;
import com.sharedfate.net.AbandonPayload;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.perk.PerkRallyShard;
import net.minecraft.util.Prediction;
import com.sharedfate.perk.effect.HolderEffect;
import com.sharedfate.sync.*;
import com.sharedfate.team.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

public final class OpsServer {
	private static OpsServer active;
	private final MinecraftServer server;
	private final OpsConfig config;
	private final OpsFiles files;
	private final Clock clock = Clock.systemUTC();
	private final String version = ClientVersionRegistry.serverModVersion();
	private final Path checkpoint;
	private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(
			Thread.ofPlatform().daemon().name("SharedFate-ops").factory());
	private OpsTimers timers;
	private OpsRun run;
	private final OpsAbandonVote vote = new OpsAbandonVote();
	private OpsPregenerator pregenerator;
	private final long origin = System.nanoTime();
	private final OpsRetry retry = new OpsRetry();
	private long nextPoll, nextStatus, nextSave, disconnectAt;
	private final Availability availability = new Availability();
	private boolean warned, numberPending, statusPending;

	private long elapsed() {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - origin);
	}

	private boolean initialized, ending, published, halted;
	private record Hit(long order, String cause) {}
	private long hitOrder, confirmedOrder;
	private final Map<UUID, Hit> pendingSources = new HashMap<>();
	private final Map<LivingEntity, Float> beforeHit = new WeakHashMap<>();

	private OpsServer(MinecraftServer server, OpsConfig config) {
		this.server = server;
		this.config = config;
		files = new OpsFiles(server.getServerDirectory().toAbsolutePath(), config, SharedFateMod.config.sharedMaxHealth);
		checkpoint = server.getWorldPath(LevelResource.ROOT).resolve("sharedfate-ops-state.json");
	}

	public static void register() {
		var loader = net.fabricmc.loader.api.FabricLoader.getInstance();
		if (loader.getEnvironmentType() != net.fabricmc.api.EnvType.SERVER) return;
		OpsConfig config;
		try {
			config = OpsConfig.load(loader.getGameDir());
		} catch (IOException | RuntimeException e) {
			throw new IllegalStateException("운영 설정을 읽을 수 없습니다.", e);
		}
		OpsMode.requireExactVersion = config.enabled && config.requireExactVersion;
		OpsMode.observers = config.observerIds;
		OpsMode.enabled = config.enabled;
		if (!config.enabled) return;
		if (config.testCommands) {
			SharedFateMod.LOGGER.warn("[OPS] 운영 시험 명령이 켜져 있습니다. 실제 운영에서는 끄십시오");
		}
		OpsNameTags.register(loader.getGameDir(), config.profilesFile);
		ConnectPayload.register();
		registerCombat();
		ServerLifecycleEvents.SERVER_STARTING.register(server -> active = new OpsServer(server, config));
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			if (active == null) return;
			OpsServer ops = active;
			ops.tick();
			// 빈 서버는 Fabric 틱 사건까지 멈춘다. 실제 처리는 항상 서버 스레드에서 한다.
			ops.heartbeat.scheduleWithFixedDelay(() -> server.execute(() -> {
				if (active == ops) ops.tick();
			}), 1, 1, TimeUnit.SECONDS);
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (active != null) active.tick();
		});
		ServerPlayerEvents.JOIN.register(player -> {
			if (active != null) active.join(player);
		});
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> {
			if (active != null && OpsMode.isObserver(player.getUUID())) player.setGameMode(GameType.SPECTATOR);
		});
		ServerPlayerEvents.LEAVE.register(player -> {
			if (active != null) active.leave(player);
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (active != null) {
				active.heartbeat.shutdownNow();
				if (active.pregenerator != null) active.pregenerator.stop();
				// 이미 정지 중이면 Connect와 두 대기를 생략하고 halt를 다시 부르지 않는다.
				if (frozen() && !active.halted) {
					try {
						active.complete(true);
					} catch (IOException | RuntimeException e) {
						SharedFateMod.LOGGER.error("정지 중 회차 종료 처리 실패", e);
					}
				} else active.persist();
				active = null;
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			OpsMode.enabled = false;
			OpsMode.observers = Set.of();
			OpsMode.assigned = Set.of();
			OpsMode.requireExactVersion = false;
		});
	}

	public static boolean pregenerating(MinecraftServer server) {
		return active != null && active.server == server
				&& active.pregenerator != null && active.pregenerator.running();
	}

	// 방어·흡수·초과 피해를 빼고 실제로 줄어든 체력만 센다. 거부된 타격은 개체를 붙잡지 않는다.
	private static void registerCombat() {
		var phase = SharedFateMod.id("ops_combat");
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((target, source, amount) -> {
			if (active != null && active.running() && !(target instanceof Player)
					&& source.getEntity() instanceof ServerPlayer player && active.run.started.contains(player.getUUID()))
				active.beforeHit.put(target, target.getHealth());
			return true;
		});
		// 드래곤 사망으로 승리 결과가 확정되기 전에 마지막 타격까지 반영한다.
		ServerLivingEntityEvents.AFTER_DEATH.addPhaseOrdering(phase, Event.DEFAULT_PHASE);
		ServerLivingEntityEvents.AFTER_DEATH.register(phase, (target, source) -> combat(target, source, true));
		ServerLivingEntityEvents.AFTER_DAMAGE.addPhaseOrdering(phase, Event.DEFAULT_PHASE);
		ServerLivingEntityEvents.AFTER_DAMAGE.register(phase, (target, source, base, taken, blocked) ->
				combat(target, source, false));
	}

	private static void combat(LivingEntity target, DamageSource source, boolean killed) {
		if (active == null || !active.running() || target instanceof Player
				|| !(source.getEntity() instanceof ServerPlayer player)) return;
		Float before = active.beforeHit.remove(target);
		active.run.combat(player.getUUID(), before == null ? 0 : before - target.getHealth(), killed);
	}

	private void tick() {
		long now = elapsed();
		if (halted) return;
		try {
			if (vote.active()) vote.tick(now, this::sendVote);
			if (retry.blocked(now)) {
				if (initialized && !statusPending && now >= nextStatus) publishStatus(now);
				return;
			}
			process(now);
			retry.success();
			if (availability.ready && config.pregenerateRadiusChunks > 0
					&& (run == null || (run.startedAt == null && run.result == null))) {
				if (pregenerator == null)
					pregenerator = OpsPregenerator.create(server.overworld(), config.pregenerateRadiusChunks);
				pregenerator.tick();
			}
		} catch (IOException | RuntimeException e) {
			if (retry.fail(now, e)) SharedFateMod.LOGGER.error("운영 회차 처리 실패, 다시 시도합니다.", e);
			else SharedFateMod.LOGGER.error("운영 회차 재시도 실패: {}", e.toString());
		}
	}

	private void process(long now) throws IOException {
		if (run == null && availability.update(server.getPlayerList().isUsingWhitelist())) {
			statusPending = true;
			if (availability.ready) initialized = false;
			else SharedFateMod.LOGGER.error("white-list 설정이 꺼져 있습니다. /whitelist on 으로 켜세요.");
		}
		if (!initialized) initialize(now);
		if (statusPending || now >= nextStatus) publishStatus(now);
		if (!availability.ready) return;
		if (run == null) {
			if (now < nextPoll) return;
			files.prepare();
			var assignment = files.poll(clock.millis(), SharedFateMod.config.maxTeamSize, true);
			nextPoll = now + 1000;
			if (assignment != null) {
				initialized = false;
				accept(assignment, now);
				initialized = true;
			} else files.pollWithdrawals(null, version, clock);
			return;
		}
		if (now >= nextPoll) {
			nextPoll = now + 1000;
			if (run.result == null || run.startedAt != null) files.pollWithdrawals(run, version, clock);
			if (run.result == null && !warned && files.hasPending()) {
				warned = true;
				SharedFateMod.LOGGER.warn("회차 중 배정 파일 발견. idle 때만 놓으세요. 수락 시 기한을 검사합니다.");
			}
		}
		if (numberPending) saveNumber();
		if (run.result == null) {
			if (run.startedAt == null) waiting();
			else {
				observe();
				if (timers.abandoned()) decide("abandoned", run.lastOnline, run.abandonedBy());
			}
		}
		if (run.result != null && !run.waitForCelebration(VictoryCelebration.isRunning(),
				OpsMode.participants(server.getPlayerList().getPlayers()).isEmpty())) finish(now);
		if (!halted && run != null && now >= nextSave) save();
	}

	static final class Availability {
		boolean ready = true;

		boolean update(boolean whitelist) {
			if (ready == whitelist) return false;
			ready = whitelist;
			return true;
		}
	}

	private void initialize(long now) throws IOException {
		whitelist(List.of());
		files.prepare();
		if (!availability.ready) {
			publishStatus(now);
			initialized = true;
			return;
		}
		var claimed = files.claimed();
		OpsRun saved = Files.exists(checkpoint)
				? OpsConfig.JSON.fromJson(Files.readString(checkpoint), OpsRun.class) : null;
		timers = new OpsTimers(System::nanoTime, config);
		if (saved != null && saved.result != null && (claimed == null || claimed.id().equals(saved.id()))) {
			setRun(saved);
			ending = true;
			publishStatus(now);
			if (run.startedAt != null) commitNumber();
			if (Files.exists(resultPath())) {
				var existing = OpsConfig.JSON.fromJson(Files.readString(resultPath()), OpsRun.Result.class);
				if (!run.result.equals(existing)) throw new IOException("기존 결과가 다릅니다: " + resultPath());
				published = true;
			}
			initialized = true;
			return;
		} else if (claimed != null) {
			if (Files.exists(files.results.resolve(claimed.id() + ".json")))
				throw new IOException("처리 중인 배정의 결과가 이미 있습니다: " + claimed.id());
			if (saved != null && saved.matches(claimed)) {
				setRun(saved);
				run.upgrade(claimed);
				if (run.startedAt == null) {
					if (run.resultNumber == 0) run.resultNumber = files.nextNumber();
					DamageLedger.clearAllRecords();
					DamageLedger.flushIfDirty();
					replaceTeam(claimed.members());
					ending = checkWithdrawal();
				} else {
					if (state() == null || !state().runStarted) {
						replaceTeam(run.started);
						state().runStarted = true;
					}
					commitNumber();
					run.restoreOffline();
					timers.empty();
					OpsEvents.fireRunStarted(server, run.id(), run.started);
				}
			} else accept(claimed, now);
		} else {
			setRun(null);
			replaceTeam(List.of());
		}
		publishStatus(now);
		initialized = true;
	}

	private void setRun(OpsRun next) {
		run = next;
		// 설정 단계에서도 같은 배정 명단으로 관전 권한을 판단한다.
		Set<UUID> members = next == null ? Set.of() : Set.copyOf(next.assignment.members());
		for (UUID id : OpsMode.updateAssignment(members)) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null) player.connection.disconnect(Component.literal(
					"배정되어 재접속이 필요합니다. /server로 다시 들어오거나 대풍마을에서 이동을 기다려 주세요."));
		}
	}

	private void accept(OpsFiles.Assignment assignment, long now) throws IOException {
		setRun(files.newRun(assignment, RunProgressManager.runNumber(), clock.millis()));
		// 후보 번호는 시작 신호 때만 확정한다.
		save();
		warned = false;
		timers = new OpsTimers(System::nanoTime, config);
		pendingSources.clear();
		beforeHit.clear();
		DamageLedger.clearAllRecords();
		DamageLedger.flushIfDirty();
		replaceTeam(assignment.members());
		ending = checkWithdrawal();
		publishStatus(now);
	}

	private boolean checkWithdrawal() {
		files.pollWithdrawals(run, version, clock);
		return run.result != null;
	}

	private void replaceTeam(List<UUID> ids) throws IOException {
		TeamManager.get(server).replaceAssignment(ids, run == null ? files.defaults : run.assignment.options());
		TeamRosterStore.saveCurrent(server);
	}

	private void waiting() throws IOException {
		Map<UUID, String> online = new LinkedHashMap<>();
		for (UUID id : run.assignment.members()) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null && player.connection.isAcceptingMessages()) {
				if (player.isSpectator()) player.setGameMode(GameType.SURVIVAL);
				online.put(id, player.getPlainTextName());
			}
		}
		boolean cancelled = timers.cancel(online.size());
		if (!cancelled && !online.isEmpty()) timers.arrive();
		if (cancelled) {
			if (!checkWithdrawal()) run.cancel(config.instance, version, clock.millis(), "no_show");
		} else if (timers.start(online.size(), run.assignment.members().size())) {
			if (checkWithdrawal()) return;
			var manager = TeamManager.get(server);
			for (UUID id : run.assignment.members()) if (!online.containsKey(id)) manager.removeMember(id);
			ServerPlayer leader = server.getPlayerList().getPlayer(online.keySet().iterator().next());
			if (manager.teamOf(leader.getUUID()) == null) replaceTeam(List.copyOf(online.keySet()));
			if (GameStartManager.start(server, leader) != GameStartManager.StartResult.STARTED) {
				throw new IllegalStateException("배정 팀을 시작하지 못했습니다.");
			}
		}
	}

	public static void started(ShareTeam team, List<ServerPlayer> players) {
		if (active == null || active.run == null || active.run.startedAt != null) return;
		OpsServer ops = active;
		Map<UUID, String> online = new LinkedHashMap<>();
		for (ServerPlayer player : players) online.put(player.getUUID(), player.getPlainTextName());
		if (Collections.disjoint(online.keySet(), ops.run.assignment.members())) return;
		if (ops.pregenerator != null) ops.pregenerator.stop();
		ops.run.start(online, ops.clock.millis());
		for (UUID id : team.members()) {
			if (!ops.run.started.contains(id)) TeamManager.get(ops.server).removeMember(id);
		}
		ops.observe();
		ops.syncParticipants();
		ops.numberPending = true;
		OpsEvents.fireRunStarted(ops.server, ops.run.id(), ops.run.started);
		ops.grantRallyShard(team);
		try {
			ops.saveNumber();
			ops.publishStatus(ops.elapsed());
			TeamRosterStore.saveCurrent(ops.server);
		} catch (IOException e) {
			SharedFateMod.LOGGER.error("시작 상태 저장 실패", e);
		}
	}

	private void grantRallyShard(ShareTeam team) {
		run.grantRallyShard(team == null ? null : team.leader(), id -> {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null || !player.connection.isAcceptingMessages()) return false;
			var stack = PerkRallyShard.createSingleUseItem();
			if (!player.addItem(stack)) player.drop(stack, false, Prediction.SERVER_ONLY);
			return true;
		});
	}

	private void commitNumber() throws IOException {
		files.commitNumber(run);
		RunProgressManager.assignmentNumber(run.number);
	}

	private void saveNumber() throws IOException {
		save();
		commitNumber();
		numberPending = false;
	}

	public enum AbandonAction { ASK, CONFIRM, YES, NO }

	static boolean canAbandon(OpsRun run, UUID id) {
		return running(run) && run.started.contains(id) && !run.left.containsKey(id);
	}

	public static int abandon(ServerPlayer player, AbandonAction action) {
		OpsServer ops = active;
		UUID id = player.getUUID();
		if (!OpsMode.enabled || ops == null || !canAbandon(ops.run, id)
				|| ops.server.getPlayerList().getPlayer(id) != player) {
			player.sendSystemMessage(Component.literal("진행 중인 게임의 시작 인원만 투표할 수 있습니다."));
			return 0;
		}
		var online = ops.run.started.stream().filter(member -> !ops.run.left.containsKey(member)
				&& ops.server.getPlayerList().getPlayer(member) != null).toList();
		var change = ops.vote.command(id, OpsNameTags.plain(player), action, online, ops.elapsed(), ops::sendVote);
		if (change == OpsAbandonVote.Change.PASSED)
			ops.decide("abandoned", ops.clock.millis(), new OpsRun.End(ops.vote.proposer(), null),
					false, ops.vote.result());
		return change == OpsAbandonVote.Change.IGNORED ? 0 : 1;
	}

	private void sendVote(UUID id, Component message) {
		ServerPlayer player = server.getPlayerList().getPlayer(id);
		if (player != null && !run.left.containsKey(id)) player.sendSystemMessage(message);
	}

	private void syncParticipants() {
		for (UUID id : run.started) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null && !run.left.containsKey(id)) sendParticipant(player);
		}
	}

	private void sendParticipant(ServerPlayer player) {
		ServerPlayNetworking.send(player, new AbandonPayload(running() && run.started.contains(player.getUUID())));
	}

	private void spectate(ServerPlayer player) {
		player.setGameMode(GameType.SPECTATOR);
		if (timers != null && timers.connected()) {
			connectLive(player);
			return;
		}
		if (running()) {
			for (UUID id : run.started) {
				ServerPlayer target = server.getPlayerList().getPlayer(id);
				if (target != null && player.teleportTo(target.level(), target.getX() + 1, target.getY(),
						target.getZ(), Set.of(), target.getYRot(), target.getXRot(), true)) return;
			}
		}
		SpawnReturn.send(server, player, "운영자 관전");
	}

	private void join(ServerPlayer player) {
		if (frozen()) {
			player.connection.disconnect(Component.literal("이미 끝난 게임입니다."));
			return;
		}
		if (OpsMode.isObserver(player.getUUID())) {
			spectate(player);
			return;
		}
		sendParticipant(player);
		UUID id = player.getUUID();
		if (!initialized || run == null || ending || !run.assignment.members().contains(id)) {
			if (server.getPlayerList().isOp(new NameAndId(player.getGameProfile())))
				player.setGameMode(GameType.SPECTATOR);
			else player.connection.disconnect(Component.literal("참가할 수 있는 배정이 없습니다."));
		} else if (run.startedAt == null) {
			boolean othersPresent = run.assignment.members().stream().anyMatch(other -> !other.equals(id)
					&& server.getPlayerList().getPlayer(other) != null);
			if (timers.cancel(othersPresent ? 1 : 0)) {
				player.connection.disconnect(Component.literal("취소된 게임입니다"));
				return;
			}
			timers.arrive();
		} else if (run.started.contains(id)) {
			timers.arrive();
			if (run.result == null) {
				run.left.remove(id);
				vote.rejoin(id, elapsed(), this::sendVote);
				run.names.put(id, player.getPlainTextName());
				grantRallyShard(TeamManager.get(server).teamOf(id));
				persist();
				OpsEvents.firePlayerRejoined(player, run.id());
			}
		} else {
			late(id);
			player.connection.disconnect(Component.literal("이미 시작된 게임입니다"));
		}
	}

	private void leave(ServerPlayer player) {
		if (!running() || !run.started.contains(player.getUUID())) return;
		run.depart(player.getUUID(), clock.millis());
		vote.leave(player.getUUID());
		if (run.left.keySet().containsAll(run.started)) timers.empty();
		persist();
	}

	public static boolean late(UUID id) {
		if (active == null || !active.running() || !active.run.assignment.members().contains(id)
				|| active.run.started.contains(id)) return false;
		if (active.run.turnedAway.add(id)) active.persist();
		return true;
	}

	public static Long startedAtMillis() {
		return active == null || active.run == null ? null : active.run.startedAt;
	}

	public static Long victoryDurationMillis() {
		OpsRun run = active == null ? null : active.run;
		return run != null && run.result != null && run.result.dragon_killed()
				? run.result.duration_ms() : null;
	}

	public static boolean frozen() {
		return active != null && active.published && active.run != null && active.run.result != null
				&& active.run.result.grace() && active.config.endGraceSeconds > 0;
	}

	public static boolean decided() {
		return active != null && active.run != null && active.run.result != null;
	}

	/** 운영자 초기화도 결과와 대응하는 v2 표식이 있어야 한다. */
	public static boolean resetRun() {
		if (active == null || !active.running()) return false;
		active.decide("reset", active.clock.millis(), null);
		return true;
	}

	private boolean running() {
		return running(run);
	}

	private static boolean running(OpsRun run) {
		return run != null && run.startedAt != null && run.result == null;
	}

	private TeamState state() {
		TeamManager manager = TeamManager.get(server);
		for (UUID id : run.started) if (manager.stateOf(id) != null) return manager.stateOf(id);
		return null;
	}

	private void observe() {
		for (UUID id : run.started) {
			var player = server.getPlayerList().getPlayer(id);
			if (player != null) run.dimensions.add(player.level().dimension().identifier().toString());
		}
	}

	public static int dragonPartySize(int fallback) {
		return active != null && active.run != null && !active.run.started.isEmpty()
				? active.run.started.size() : fallback;
	}

	public static void trial() {
		if (active != null && active.running() && !active.run.trial) {
			active.run.trial = true;
			active.persist();
		}
	}

	private static String cause(DamageSource source) {
		if (source.getEntity() != null)
			return BuiltInRegistries.ENTITY_TYPE.getKey(source.getEntity().getType()).toString();
		return source.typeHolder().unwrapKey().map(key -> key.identifier().toString()).orElse(source.getMsgId());
	}

	public static void source(UUID id, DamageSource source) {
		if (active != null && active.running() && active.run.started.contains(id))
			active.pendingSources.put(id, new Hit(++active.hitOrder, cause(source)));
	}

	public static void damage(UUID id, float damage) {
		if (active == null || !active.running() || !active.run.started.contains(id)) return;
		OpsRun run = active.run;
		run.damage.merge(id, (double) damage, Double::sum);
		// 공유 체력은 명단 순서로 합산한다. 마지막 피해자는 실제 피격 순서로 정한다.
		Hit hit = active.pendingSources.remove(id);
		if (hit != null) {
			run.sources.put(id, hit.cause());
			if (hit.order() > active.confirmedOrder) {
				active.confirmedOrder = hit.order();
				run.lastHit = id;
			}
		} else {
			run.lastHit = id;
		}
	}

	public static void wipe(UUID dead, DamageSource source, boolean mirrored) {
		if (active == null || !active.running() || !active.run.started.contains(dead)) return;
		OpsRun run = active.run;
		UUID victim = mirrored && run.lastHit != null ? run.lastHit : dead;
		String cause = mirrored ? run.sources.get(victim) : cause(source);
		if (cause != null) run.sources.put(victim, cause);
		active.decide("wipe", active.clock.millis(), new OpsRun.End(victim, cause));
	}

	static String testClearError(OpsRun run, boolean victory, UUID killer) {
		if (victory) return "이미 승리 판정이 났습니다.";
		if (!running(run)) return "진행 중(running)인 운영 게임이 없습니다.";
		if (killer != null && !run.started.contains(killer)) return "시작 명단에 없는 플레이어입니다.";
		return null;
	}

	static VictoryTeamResolver.Resolution resolveTestClear(TeamManager manager, UUID killer) {
		return VictoryTeamResolver.resolve(manager, new VictoryTeamResolver.Candidates(killer, null, null));
	}

	/** 실패하면 사유를, 승리를 처리하면 null을 돌려준다. */
	public static String testClear(MinecraftServer server, UUID killer) {
		String error = testClearError(active == null ? null : active.run, RunProgressManager.isVictory(), killer);
		if (error != null) return error;
		var resolved = resolveTestClear(TeamManager.get(server), killer);
		if (!RunProgressManager.applyVictory(server, resolved, true)) return "아직 시작하지 않은 팀입니다.";
		SharedFateMod.LOGGER.warn("[OPS] 시험 명령으로 clear 판정 run={} killer={}", active.run.id(), killer);
		return null;
	}

	public static void clear(UUID killer, boolean test) {
		if (active != null && active.running())
			active.decide("clear", active.clock.millis(), new OpsRun.End(killer, null), test);
	}

	/** 전원 이탈이나 재시작에 대비해 마지막 배정을 즉시 저장한다. */
	public static void holderChanged(String id, UUID holder) {
		if (active != null && active.running()) recordHolder(active.run, id, holder, active::persist);
	}

	static void recordHolder(OpsRun run, String id, UUID holder, Runnable persist) {
		if (!OpsMode.enabled || holder == null || !run.started.contains(holder)) return;
		if (!holder.equals(run.holders.put(id, holder))) persist.run();
	}

	public static void rerolled(UUID player) {
		if (active == null || !active.running() || !active.run.started.contains(player)) return;
		active.run.rerollsUsed++;
		active.persist();
	}

	public static void perkChosen(TeamState state, String id, UUID chooser, int milestone, String rerollId,
			OpsPerkWatch.Source source, List<String> gained) {
		if (active == null || !active.running() || state != active.state()) return;
		active.run.choice(state, id, chooser, milestone, active.clock.millis(), rerollId);
		active.run.recordSources(id, source, gained, rerollId);
		active.persist();
	}

	static List<String> watchedPerks() {
		TeamState state = active != null && active.running() ? active.state() : null;
		return state == null ? List.of(OpsPerkWatch.EMPTY)
				: OpsPerkWatch.lines(state, active.run, id -> OpsPerkWatch.name(active.server, id), OpsPerkWatch::label);
	}

	static OpsRun.Perk resultPerk(OpsRun run, String id) {
		var perk = PerkRegistry.byId(id).orElse(null);
		var choice = run.choices.get(id);
		boolean hasHolder = perk != null && perk.effects().stream().anyMatch(HolderEffect.class::isInstance);
		return new OpsRun.Perk(id, perk == null ? null : perk.rarity().id(), hasHolder ? run.holders.get(id) : null,
				choice == null ? null : choice.chooser(), choice == null ? null : choice.at(),
				choice == null ? null : choice.level(), perk == null ? id : perk.name());
	}

	private void decide(String outcome, long end, OpsRun.End by) {
		decide(outcome, end, by, false);
	}

	private void decide(String outcome, long end, OpsRun.End by, boolean test) {
		decide(outcome, end, by, test, null);
	}

	private void decide(String outcome, long end, OpsRun.End by, boolean test, OpsRun.Abandon abandon) {
		observe();
		TeamState state = state();
		List<OpsRun.Perk> perks = new ArrayList<>();
		if (state != null) for (String id : state.ownedPerks) {
			perks.add(resultPerk(run, id));
		}
		run.finish(config.instance, version, outcome, end, by, state == null ? 0 : state.xpLevel,
				server.overworld().getSeed(), perks, test, abandon);
		persist();
		vote.close();
		syncParticipants();
	}

	private Path resultPath() {
		return files.results.resolve(run.id() + ".json");
	}

	private void finish(long now) throws IOException {
		if (!ending) {
			ending = true;
			publishStatus(now);
		}
		if (!published) {
			save();
			OpsFiles.write(resultPath(), run.result, true);
			published = true;
			OpsEvents.fireRunEnded(server, run.id(), run.result.outcome());
		}
		if (!run.result.resetWorld()) {
			if ("withdrawn".equals(run.result.cancel_reason())) {
				if (disconnectAt == 0) files.pollWithdrawals(run, version, clock);
				if (!returnWithdrawn(now)) return;
			}
			files.done(run.id());
			replaceTeam(List.of());
			Files.deleteIfExists(checkpoint);
			setRun(null);
			disconnectAt = 0;
			ending = published = false;
			publishStatus(now);
			return;
		}
		complete(false);
	}

	private void complete(boolean stopping) throws IOException {
		var players = server.getPlayerList().getPlayers();
		if (!finishPublished(files, run.result, timers, server.getServerDirectory(), server.getWorldPath(LevelResource.ROOT),
				stopping, players.stream().anyMatch(player -> OpsMode.isObserver(player.getUUID())),
				players.isEmpty(), this::countdown, this::returnPlayers)) return;
		if (!stopping) WorldResetCoordinator.haltOps(server);
		halted = true;
	}

	static boolean finishPublished(OpsFiles files, OpsRun.Result result, OpsTimers timers, Path root, Path world,
			boolean stopping, boolean observer, boolean empty, java.util.function.IntConsumer countdown,
			Runnable connect) throws IOException {
		if (!stopping && !timers.readyToFinish(result, observer, empty, countdown, connect)) return false;
		files.done(result.run_id());
		WorldResetCoordinator.writeOpsMarker(root, world, result.run_id());
		return true;
	}

	private ServerPlayer revive(ServerPlayer player) {
		if (!player.isDeadOrDying()) return player;
		var connection = player.connection;
		connection.player = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
		connection.resetPosition();
		return connection.player;
	}

	private void countdown(int seconds) {
		if (seconds == config.endGraceSeconds) {
			com.sharedfate.perk.PerkChoiceSession.tick(server);
			RunProgressManager.hideBossBar();
			for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
				if (!run.started.contains(player.getUUID())) continue;
				var level = player.level();
				var pos = player.position();
				float yaw = player.getYRot(), pitch = player.getXRot();
				var spectator = revive(player);
				spectator.setGameMode(GameType.SPECTATOR);
				if (spectator != player)
					spectator.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), yaw, pitch, true);
			}
		}
		var title = Component.literal(run.result.dragon_killed() ? "승리!" : "게임 오버");
		var remaining = Component.literal(countdownSubtitle(seconds));
		for (var player : server.getPlayerList().getPlayers()) {
			if (!run.started.contains(player.getUUID())) continue;
			TitleMessenger.showTitle(player, title, remaining, 0, 30, 0);
			TitleMessenger.showActionBar(player, remaining);
		}
	}

	static String countdownSubtitle(int seconds) {
		return seconds + "초 뒤 대풍마을로 돌아갑니다";
	}

	// 전환 패킷을 받지 못한 접속이 다음 배정에 섞이지 않도록 잠깐만 기다린다.
	private boolean returnWithdrawn(long now) {
		var players = run.assignment.members().stream().map(server.getPlayerList()::getPlayer)
				.filter(Objects::nonNull).filter(player -> player.connection.isAcceptingMessages()).toList();
		if (players.isEmpty()) return true;
		var message = Component.literal("출발이 취소되어 대풍마을로 돌아갑니다");
		if (disconnectAt == 0) {
			disconnectAt = now + 1000;
			for (var player : players) {
				player.sendSystemMessage(message);
				connectLive(player);
			}
		}
		if (now < disconnectAt) return false;
		for (var player : players) player.connection.disconnect(message);
		return true;
	}

	private void connectLive(ServerPlayer player) {
		ServerPlayNetworking.send(player, new ConnectPayload(config.liveServerName));
	}

	private void returnPlayers() {
		var list = server.getPlayerList();
		for (var player : List.copyOf(list.getPlayers())) revive(player);
		TitleMessenger.showTitle(list.getPlayers(), Component.literal("대풍마을로 돌아갑니다"), null, 0, 60, 10);
		for (var player : list.getPlayers()) {
			if (timers.inGrace() && run.started.contains(player.getUUID())) {
				TitleMessenger.showActionBar(player, Component.empty());
			}
			connectLive(player);
		}
	}

	private void publishStatus(long now) throws IOException {
		statusPending = true;
		var status = OpsRun.status(run, ending, config.instance, version, clock.millis(), availability.ready, files.runOptions);
		whitelist(status.allowed());
		OpsFiles.write(files.status, status, false);
		nextStatus = now + 30_000;
		statusPending = false;
	}

	private void whitelist(List<UUID> allowed) {
		var list = server.getPlayerList().getWhiteList();
		for (var entry : List.copyOf(list.getEntries())) {
			var profile = entry.getUser();
			if (profile != null && !allowed.contains(profile.id())) list.remove(profile);
		}
		for (UUID id : allowed) {
			var profile = new NameAndId(id, run.names.getOrDefault(id, id.toString().substring(0, 8)));
			if (!list.isWhiteListed(profile)) list.add(new UserWhiteListEntry(profile));
		}
	}

	private void save() throws IOException {
		if (running()) run.seen(clock.millis());
		OpsFiles.write(checkpoint, run, false);
		nextSave = elapsed() + 5000;
	}

	private void persist() {
		if (run == null || halted || !initialized) return;
		try {
			save();
		} catch (IOException e) {
			nextSave = 0;
			SharedFateMod.LOGGER.error("운영 회차 복구 정보 저장 실패", e);
		}
	}
}
