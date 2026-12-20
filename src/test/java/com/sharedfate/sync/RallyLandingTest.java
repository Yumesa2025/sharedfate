package com.sharedfate.sync;

import com.sharedfate.TestBootstrap;
import net.minecraft.core.BlockPos;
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
		for (var block : List.of(Blocks.STONE, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.POWDER_SNOW, Blocks.LAVA)) {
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

	@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
	@Override public BlockState getBlockState(BlockPos pos) {
		return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
	}
	@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
	@Override public int getHeight() { return 384; }
	@Override public int getMinY() { return -64; }
}
