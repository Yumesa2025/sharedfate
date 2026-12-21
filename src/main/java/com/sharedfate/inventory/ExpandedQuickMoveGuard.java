package com.sharedfate.inventory;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** 쉬프트 클릭에서 잠긴 추가 칸만 걸러내고 이동 결과는 바닐라에 맡긴다. */
public final class ExpandedQuickMoveGuard {
	/**
	 * 바닐라 {@code quickMoveStack} 을 부르는 통로.
	 *
	 * <p>Mixin 은 {@code Operation} 을, 시험은 {@code menu::quickMoveStack} 을 넘긴다.
	 */
	@FunctionalInterface
	public interface VanillaQuickMove {
		ItemStack call(Player player, int index);
	}

	private ExpandedQuickMoveGuard() {
	}

	public static ItemStack quickMove(
			AbstractContainerMenu menu, Player player, int index, VanillaQuickMove vanilla) {
		if (fromExtraSlot(menu, index)) {
			Slot source = menu.getSlot(index);
			if (!source.isActive() || !source.mayPickup(player)) {
				return ItemStack.EMPTY;
			}
		}
		return vanilla.call(player, index);
	}

	/**
	 * 출발 칸이 <b>추가 27칸</b>인지 본다.
	 *
	 * <p>확장이 꺼져 있으면 여기서 곧바로 거짓이 된다. 크리에이티브 목록처럼
	 * 추가 칸을 붙이지 않은 메뉴도 마찬가지다.
	 */
	public static boolean fromExtraSlot(AbstractContainerMenu menu, int index) {
		if (!ExpandedInventoryManager.enabled() || !(menu instanceof ExpandedMenuLayout layout)) {
			return false;
		}
		int extraStart = layout.sharedfate$extraSlotStart();
		int playerStart = layout.sharedfate$playerSlotStart();
		if (extraStart < 0 || playerStart < 0
				|| extraStart + ExpandedInventoryManager.EXTRA_SIZE > menu.slots.size()
				|| index < extraStart
				|| index >= extraStart + ExpandedInventoryManager.EXTRA_SIZE) {
			return false;
		}
		return menu.getSlot(index) instanceof ExpandedInventorySlot;
	}
}
