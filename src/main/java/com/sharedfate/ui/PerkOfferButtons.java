package com.sharedfate.ui;

/** 다시 뽑기가 없으면 현재 증강 단추만 왼쪽 열에 남긴다. */
public record PerkOfferButtons(int rerollX, int rerollWidth, int ownedX, boolean showOwned) {
	public static final int OWNED_WIDTH = 78;
	public static final int ROW_HEIGHT = 16;
	private static final int GAP = 4;

	public static PerkOfferButtons fit(int width, int margin, boolean showReroll) {
		if (!showReroll) {
			return new PerkOfferButtons(0, 0, margin, true);
		}
		int available = width - 2 * margin;
		int reroll = Math.min(140, Math.max(80, available));
		int center = (width - reroll) / 2;
		int pair = OWNED_WIDTH + GAP + reroll;
		if (pair > available) {
			return new PerkOfferButtons(center, reroll, 0, false);
		}
		int left = center - GAP - OWNED_WIDTH;
		if (left < margin) {
			left = (width - pair) / 2;
		}
		return new PerkOfferButtons(left + OWNED_WIDTH + GAP, reroll, left, true);
	}

	public int columnWidth() {
		return rerollWidth == 0 ? OWNED_WIDTH : 0;
	}

	public int ownedHeight() {
		return rerollWidth == 0 ? 14 : ROW_HEIGHT;
	}

	/** 단추 줄 위에서만 모달을 맞춰 바깥 테두리까지 닫기 단추와 떨어뜨린다. */
	public int modalHeight(int screenHeight, int ownedTop) {
		return rerollWidth == 0 ? screenHeight : ownedTop;
	}
}
