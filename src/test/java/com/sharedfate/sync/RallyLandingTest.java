package com.sharedfate.sync;

import com.sharedfate.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RallyLandingTest implements BlockGetter {
	private final Map<BlockPos, BlockState> blocks = new HashMap<>();
	private final BlockPos feet = new BlockPos(0, 64, 0);
	private final Vec3 origin = new Vec3(0.4, 64, 0.6);

	@BeforeAll static void setup() { TestBootstrap.ensureInitialized(); }

	@Test void 발과_머리의_충돌과_위험_블록을_피한다() {
		blocks.put(feet.below(), Blocks.STONE.defaultBlockState());
		assertEquals(origin, RallyLanding.find(this, origin, 1, pos -> true));
		for (var block : List.of(Blocks.STONE, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.POWDER_SNOW, Blocks.LAVA,
				Blocks.SWEET_BERRY_BUSH, Blocks.WITHER_ROSE, Blocks.CACTUS)) {
			for (var pos : List.of(feet, feet.above())) {
				blocks.put(pos, block.defaultBlockState());
				assertNotEquals(origin, RallyLanding.find(this, origin, 1, p -> true));
				blocks.remove(pos);
			}
		}
	}

	@Test void 거인의_키와_옆_칸에_걸친_몸도_검사한다() {
		blocks.put(feet.below(), Blocks.STONE.defaultBlockState());
		blocks.put(feet.above(2), Blocks.LAVA.defaultBlockState());
		assertNull(RallyLanding.find(this, origin, 1.3, p -> true));
		blocks.put(feet.west(), Blocks.FIRE.defaultBlockState());
		assertEquals(new Vec3(0.5, 64, 0.5), RallyLanding.find(this, new Vec3(0.1, 64, 0.5), 1, p -> true));
	}

	@Test void 공중이면_범위와_경계_안에서만_바닥을_찾는다() {
		blocks.put(feet.offset(4, -1, 0), Blocks.STONE.defaultBlockState());
		blocks.put(feet.offset(0, 4, 0), Blocks.STONE.defaultBlockState());
		assertNull(RallyLanding.find(this, origin, 1, pos -> true));
		blocks.put(feet.offset(3, -5, 0), Blocks.STONE.defaultBlockState());
		assertEquals(new Vec3(3.5, 60, 0.5), RallyLanding.find(this, origin, 1, pos -> true));
		assertNull(RallyLanding.find(this, origin, 1, pos -> pos.getX() < 3));
	}

	@Test void 낮은_발판과_점프는_소수_좌표를_유지한다() {
		var snow = Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 3);
		var stairs = Blocks.OAK_STAIRS.defaultBlockState();
		for (var entry : Map.of(Blocks.OAK_SLAB.defaultBlockState(), 0.5, stairs, 1.0,
				Blocks.FARMLAND.defaultBlockState(), 0.9375, Blocks.DIRT_PATH.defaultBlockState(), 0.9375,
				Blocks.MOSS_CARPET.defaultBlockState(), 0.0625, snow, 0.25,
				Blocks.OAK_LEAVES.defaultBlockState(), 1.0, Blocks.STONE.defaultBlockState(), 1.42).entrySet()) {
			blocks.put(feet, entry.getKey());
			var spot = origin.add(0, entry.getValue(), 0);
			assertEquals(spot, RallyLanding.find(this, spot, 1, p -> true), entry.getKey().toString());
		}
	}

	@Test void 사다리와_덩굴과_깊은_물은_바닥이_없어도_복귀한다() {
		for (var block : List.of(Blocks.LADDER, Blocks.VINE, Blocks.WATER)) {
			blocks.put(feet, block.defaultBlockState());
			var spot = new Vec3(0.5, 64.35, 0.5);
			assertEquals(spot, RallyLanding.find(this, spot, 1, p -> true));
		}
		blocks.put(feet.above(), Blocks.WATER.defaultBlockState());
		assertEquals(origin, RallyLanding.find(this, origin, 1, p -> true));
	}

	@Test void 헤엄치는_몸이_들어가는_물속이면_원위치를_유지한다() {
		blocks.put(feet, Blocks.WATER.defaultBlockState());
		blocks.put(feet.above(), Blocks.STONE.defaultBlockState());
		var swimming = EntityDimensions.scalable(0.6f, 0.6f);
		assertEquals(origin, RallyLanding.find(this, origin, swimming, p -> true));
		assertNotEquals(origin, RallyLanding.find(this, origin, 1, p -> true));
	}

	@Test void 위험한_원위치에서는_가까운_반_블록으로_옮긴다() {
		blocks.put(feet.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
		blocks.put(feet.east(), Blocks.OAK_SLAB.defaultBlockState());
		for (var block : List.of(Blocks.LAVA, Blocks.POWDER_SNOW, Blocks.STONE, Blocks.AIR)) {
			blocks.put(feet, block.defaultBlockState());
			if (block == Blocks.STONE) blocks.put(feet.above(), Blocks.STONE.defaultBlockState());
			else blocks.remove(feet.above());
			assertEquals(new Vec3(1.5, 64.5, 0.5), RallyLanding.find(this, origin, 1, p -> true));
		}
	}

	@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
	@Override public BlockState getBlockState(BlockPos pos) {
		return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
	}
	@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
	@Override public int getHeight() { return 384; }
	@Override public int getMinY() { return -64; }
}
