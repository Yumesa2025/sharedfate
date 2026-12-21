package com.sharedfate.inventory;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * 창이 받지 않은 물건은 위 세 줄과 추가 칸 모두 핫바로 보낸다.
 * 말 인벤토리처럼 옮기고도 빈 스택을 반환하는 메뉴가 있으므로 실제 감소량으로
 * 성공을 판단한다. doClick이 같은 물건을 다시 누를 때마다 개수가 줄어야 한다.
 */
public final class ExpandedQuickMoveFallback {
	/**
	 * 바닐라 {@code quickMoveStack} 을 부르는 통로.
	 *
	 * <p>Mixin 은 {@code Operation} 을, 시험은 {@code menu::quickMoveStack} 을 넘긴다.
	 */
	@FunctionalInterface
	public interface VanillaQuickMove {
		ItemStack call(Player player, int index);
	}

	private ExpandedQuickMoveFallback() {
	}

	/**
	 * 바닐라를 먼저 부르고, 화면이 아무것도 하지 않았을 때만 대신 옮긴다.
	 *
	 * @param index 쉬프트 클릭한 메뉴 슬롯 번호
	 * @return {@code doClick} 이 기대하는 값 — 옮긴 것이 있으면 원본 사본, 아니면 빈 스택
	 */
	public static ItemStack quickMove(
			AbstractContainerMenu menu, Player player, int index, VanillaQuickMove vanilla) {
		if (!ExpandedInventoryManager.enabled() || !(menu instanceof ExpandedMenuLayout layout)
				|| layout.sharedfate$extraSlotStart() < 0) {
			return vanilla.call(player, index);
		}
		int start = layout.sharedfate$playerSlotStart();
		boolean main = start >= 0 && index >= start && index < start + ExpandedInventoryManager.EXTRA_SIZE;
		if (!main && !fromExtraSlot(menu, index)) {
			return vanilla.call(player, index);
		}

		Slot source = menu.getSlot(index);
		if (!source.isActive() || !source.hasItem() || !source.mayPickup(player)) {
			return ItemStack.EMPTY;
		}
		ItemStack before = source.getItem().copy();
		vanilla.call(player, index);
		ItemStack after = source.getItem();
		if (after.getCount() < before.getCount()) {
			return before;
		}
		return ItemStack.matches(before, after) ? moveOut(menu, player, index) : ItemStack.EMPTY;
	}

	/**
	 * 출발 칸이 <b>추가 27칸</b>인지 본다.
	 *
	 * <p>확장이 꺼져 있거나 팀이 없으면 여기서 곧바로 거짓이 된다. 크리에이티브 목록처럼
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

	private static ItemStack moveOut(AbstractContainerMenu menu, Player player, int index) {
		Slot slot = menu.getSlot(index);
		if (!slot.hasItem() || !slot.mayPickup(player)) {
			return ItemStack.EMPTY;
		}
		int playerStart = ((ExpandedMenuLayout) menu).sharedfate$playerSlotStart();
		ItemStack stack = slot.getItem();
		ItemStack original = stack.copy();

		if (!ExpandedInventoryMoves.move(
				menu, stack, ExpandedInventoryMoves.hotbarOrder(playerStart), false)) {
			return ItemStack.EMPTY;
		}

		if (stack.isEmpty()) {
			slot.setByPlayer(ItemStack.EMPTY, original);
		} else {
			slot.setChanged();
		}
		if (stack.getCount() >= original.getCount()) {
			// 개수가 그대로면 반복문이 끝나지 않는다. 반드시 빈 스택을 돌려준다.
			return ItemStack.EMPTY;
		}
		slot.onTake(player, stack);
		return original;
	}
}
