package com.sharedfate.sync;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.WaterFluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/** 운영 정거장 복귀 시 공중이었던 자리도 발판이 없으면 피한다. */
final class RallyLanding {
	private RallyLanding() {}

	static @Nullable Vec3 find(BlockGetter level, Vec3 origin, double scale,
			Predicate<BlockPos> inside) {
		return find(level, origin, EntityDimensions.scalable((float) (0.6 * scale), (float) (1.8 * scale)), inside);
	}

	static @Nullable Vec3 find(BlockGetter level, Vec3 origin, EntityDimensions dimensions,
			Predicate<BlockPos> inside) {
		BlockPos base = BlockPos.containing(origin);
		if (safe(level, origin, dimensions, inside, true)) return origin;
		// 수평 반경 3인 정수 좌표에서 |x| + |z|는 최대 4다. 높이 차 4까지 더한다.
		for (BlockPos pos : BlockPos.withinManhattan(base, 8)) {
			int dx = pos.getX() - base.getX(), dz = pos.getZ() - base.getZ();
			if (dx * dx + dz * dz > 9 || Math.abs(pos.getY() - base.getY()) > 4) continue;
			Vec3 center = Vec3.atBottomCenterOf(pos);
			if (safe(level, center, dimensions, inside, false)) return center;
			// 반 블록·카펫처럼 칸 안에서 끝나는 발판 위도 찾는다.
			for (AABB part : level.getBlockState(pos).getCollisionShape(level, pos).toAabbs()) {
				if (part.maxY >= 1 || pos.getY() - base.getY() >= 4) continue;
				Vec3 surface = center.add(0, part.maxY, 0);
				if (safe(level, surface, dimensions, inside, false)) return surface;
			}
		}
		return null;
	}

	private static boolean safe(BlockGetter level, Vec3 spot, EntityDimensions dimensions,
			Predicate<BlockPos> inside, boolean original) {
		AABB body = dimensions.makeBoundingBox(spot).deflate(1.0E-7);
		if (spot.y < level.getMinY() || body.maxY > level.getMinY() + level.getHeight()) return false;
		AABB below = new AABB(body.minX, spot.y - 0.5000001, body.minZ, body.maxX, spot.y, body.maxZ);
		boolean supported = false;
		// 울타리처럼 윗칸으로 튀어나오는 충돌 모양까지 확인한다.
		for (BlockPos pos : BlockPos.betweenClosed(body.expandTowards(0, -1.5, 0))) {
			var state = level.getBlockState(pos);
			if (body.intersects(pos)) {
				if (!inside.test(pos)
						|| state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
						|| state.is(Blocks.POWDER_SNOW) || state.is(Blocks.CACTUS)
						|| state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)) return false;
				if (original && (state.getFluidState().getType() instanceof WaterFluid
						&& body.minY < pos.getY() + state.getFluidState().getOwnHeight()
						|| state.is(Blocks.LADDER) || state.is(Blocks.VINE))) {
					supported = true;
				}
			}
			for (AABB part : state.getCollisionShape(level, pos).toAabbs()) {
				AABB shape = part.move(pos);
				if (body.intersects(shape)) return false;
				if (below.intersects(shape)) {
					if (state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS)
							|| state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)) return false;
					supported = true;
				}
			}
		}
		return supported;
	}
}
