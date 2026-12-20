package com.sharedfate.sync;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/** 운영 정거장 복귀 시 공중이었던 자리도 발판이 없으면 피한다. */
final class RallyLanding {
	private RallyLanding() {}

	static @Nullable Vec3 find(BlockGetter level, Vec3 origin, double scale,
			Predicate<BlockPos> inside) {
		BlockPos base = BlockPos.containing(origin);
		if (origin.y == base.getY() && safe(level, origin, scale, inside)) return origin;
		// 수평 반경 3인 정수 좌표에서 |x| + |z|는 최대 4다. 높이 차 4까지 더한다.
		for (BlockPos pos : BlockPos.withinManhattan(base, 8)) {
			int dx = pos.getX() - base.getX(), dz = pos.getZ() - base.getZ();
			if (dx * dx + dz * dz > 9 || Math.abs(pos.getY() - base.getY()) > 4) continue;
			Vec3 center = Vec3.atBottomCenterOf(pos);
			if (safe(level, center, scale, inside)) return center;
		}
		return null;
	}

	private static boolean safe(BlockGetter level, Vec3 spot, double scale, Predicate<BlockPos> inside) {
		BlockPos floor = BlockPos.containing(spot).below();
		int height = Math.max(2, (int) Math.ceil(1.8 * scale));
		if (floor.getY() < level.getMinY() || spot.y + height > level.getMinY() + level.getHeight()
				|| !inside.test(floor.above())) return false;
		var support = level.getBlockState(floor);
		if (!support.isFaceSturdy(level, floor, Direction.UP) || support.is(Blocks.MAGMA_BLOCK)
				|| support.is(Blocks.CAMPFIRE) || support.is(Blocks.SOUL_CAMPFIRE)) return false;
		// 칸 경계에 걸치거나 거인 증강으로 키가 커져도 서 있을 때 몸 전체가 들어가야 한다.
		double half = 0.3 * scale;
		BlockPos min = BlockPos.containing(spot.x - half, spot.y, spot.z - half);
		BlockPos max = BlockPos.containing(spot.x + half, spot.y + height - 1, spot.z + half);
		for (BlockPos part : BlockPos.betweenClosed(min, max)) {
			if (!inside.test(part) || !clear(level, part)) return false;
		}
		return true;
	}

	private static boolean clear(BlockGetter level, BlockPos pos) {
		var state = level.getBlockState(pos);
		return !state.is(Blocks.LAVA) && !state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE)
				&& !state.is(Blocks.POWDER_SNOW) && state.getCollisionShape(level, pos).isEmpty();
	}
}
