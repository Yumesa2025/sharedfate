package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class OpsPregeneratorTest implements OpsPregenerator.Requests {
	private final ChunkPos center = new ChunkPos(-5, 7);
	private final Set<ChunkPos> seen = new HashSet<>();
	private final Map<ChunkPos, CompletableFuture<Void>> active = new HashMap<>();

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	public CompletableFuture<?> load(ChunkPos pos) {
		assertTrue(seen.add(pos));
		assertTrue(active.size() < 16);
		var future = new CompletableFuture<Void>();
		active.put(pos, future);
		return future;
	}

	public void release(ChunkPos pos) {
		assertNotNull(active.remove(pos));
	}

	@Test void 반경이_0이면_요청하지_않는다() {
		var generator = new OpsPregenerator(center, 0, this);
		generator.tick();
		assertFalse(generator.running());
		assertTrue(seen.isEmpty());
	}

	@Test void 시작_신호에서_티켓을_풀고_남은_요청을_버린다() {
		var generator = new OpsPregenerator(center, 4, this);
		generator.tick();
		generator.tick();
		assertEquals(16, seen.size());
		generator.stop();
		assertFalse(generator.running());
		generator.tick();
		assertTrue(active.isEmpty());
		assertEquals(16, seen.size());
	}

	@Test void 동시_16개로_스폰_정사각형을_한_번씩_생성한다() {
		var generator = new OpsPregenerator(center, 2, this);
		generator.tick();
		assertTrue(generator.running());
		active.values().iterator().next().complete(null);
		generator.tick();
		assertEquals(17, seen.size());
		assertEquals(16, active.size());
		for (int i = 0; i < 2; i++) {
			active.values().forEach(future -> future.complete(null));
			generator.tick();
		}
		assertTrue(active.isEmpty());
		assertEquals(25, seen.size());
		assertFalse(generator.running());
		for (int x = -7; x <= -3; x++)
			for (int z = 5; z <= 9; z++) assertTrue(seen.contains(new ChunkPos(x, z)));
	}

	@Test void 실패하면_남은_티켓도_해제한다() {
		var generator = new OpsPregenerator(center, 3, this);
		generator.tick();
		active.values().iterator().next().completeExceptionally(new IllegalStateException());
		generator.tick();
		assertFalse(generator.running());
		assertTrue(active.isEmpty());
		generator.tick();
		assertEquals(16, seen.size());
	}
}
