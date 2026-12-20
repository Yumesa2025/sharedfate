package com.sharedfate.ops;

import com.sharedfate.SharedFateMod;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class OpsPregenerator {
	interface Requests {
		CompletableFuture<?> load(ChunkPos pos);
		void release(ChunkPos pos);
	}

	static OpsPregenerator create(ServerLevel level, int radius) {
		var source = level.getChunkSource();
		// 26.4의 getChunkFuture는 서버 스레드에서 managedBlock으로 기다린다.
		// addTicketAndLoadWithRadius는 반경 0이면 중심 한 청크의 FULL 미래값을 바로 돌려준다.
		// PLAYER_LOADING과 값이 겹치지 않도록 하며 빈 차원에서도 생성이 진행되게 한다.
		var ticket = new TicketType(0, TicketType.FLAG_LOADING | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
		return new OpsPregenerator(ChunkPos.containing(level.getRespawnData().pos()), radius, new Requests() {
			public CompletableFuture<?> load(ChunkPos pos) {
				return source.addTicketAndLoadWithRadius(ticket, pos, 0);
			}
			public void release(ChunkPos pos) {
				source.removeTicketWithRadius(ticket, pos, 0);
			}
		});
	}

	private final Requests requests;
	private final ChunkPos center;
	private final int radius;
	private final long width, total;
	private final Map<ChunkPos, CompletableFuture<?>> pending = new HashMap<>();
	private long start, next, completed;
	private int milestone = 25;
	private boolean stopped;

	OpsPregenerator(ChunkPos center, int radius, Requests requests) {
		this.center = center;
		this.radius = radius;
		this.requests = requests;
		width = 2L * radius + 1;
		total = width * width;
		stopped = radius == 0;
	}

	boolean running() {
		return !stopped;
	}

	void stop() {
		stopped = true;
		pending.keySet().forEach(requests::release);
		pending.clear();
	}

	void tick() {
		if (stopped) return;
		try {
			if (next == 0) {
				start = System.nanoTime();
				SharedFateMod.LOGGER.info("청크 미리 생성 시작 R={} 중심={} 총 {}개", radius, center, total);
			}
			var it = pending.entrySet().iterator();
			while (it.hasNext()) {
				var entry = it.next();
				if (!entry.getValue().isDone()) continue;
				if (entry.getValue().getNow(null) instanceof ChunkResult<?> result && !result.isSuccess())
					throw new IllegalStateException("청크 생성 실패 " + entry.getKey());
				requests.release(entry.getKey());
				it.remove();
				completed++;
			}
			while (milestone <= 100 && completed >= Math.ceil(total * (milestone / 100.0))) {
				long ms = Math.max(1, (System.nanoTime() - start) / 1_000_000);
				SharedFateMod.LOGGER.info("청크 미리 생성 {}% ({}/{}) {} ms, {} 청크/초", milestone,
						completed, total, ms, Math.round(completed * 1000.0 / ms));
				milestone += 25;
			}
			if (completed == total) stopped = true;
			while (pending.size() < 16 && next < total) {
				var pos = new ChunkPos(center.x() + (int)(next % width - radius),
						center.z() + (int)(next / width - radius));
				// 요청 도중 예외가 나도 이미 추가된 티켓을 stop에서 회수한다.
				pending.put(pos, null);
				pending.put(pos, requests.load(pos));
				next++;
			}
		} catch (RuntimeException e) {
			stop();
			SharedFateMod.LOGGER.error("청크 미리 생성 중단", e);
		}
	}
}
