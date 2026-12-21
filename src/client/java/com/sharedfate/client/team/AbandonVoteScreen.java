package com.sharedfate.client.team;

import com.sharedfate.client.ForcedScreens;
import com.sharedfate.net.AbandonPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class AbandonVoteScreen extends Screen {
	private static AbandonPayload state;
	private static long deadline;

	private AbandonVoteScreen() {
		super(Component.literal("도전 포기 투표"));
	}

	public static void clear() { state = null; }
	public static boolean participant() { return state != null && state.participant(); }
	static AbandonPayload state() { return state; }

	static boolean update(AbandonPayload next) {
		boolean fresh = state == null || next.id() != state.id();
		state = next;
		deadline = System.nanoTime() + next.remaining() * 1_000_000L;
		return fresh;
	}

	public static void receive(Minecraft client, AbandonPayload next) {
		boolean fresh = update(next);
		if (!next.canVote() && client.gui.screen() instanceof AbandonVoteScreen screen) screen.onClose();
		// ESC로 닫은 창은 개표 상황이 바뀌어도 다시 띄우지 않는다.
		if (fresh && next.canVote() && ForcedScreens.allowsAbandonVote(client.gui.screen())) open(client);
	}

	static void open(Minecraft client) {
		if (state != null && state.canVote()) ForcedScreens.show(client, new AbandonVoteScreen());
	}

	static void send(int id, boolean support) {
		if (ClientPlayNetworking.canSend(AbandonPayload.Request.TYPE))
			ClientPlayNetworking.send(new AbandonPayload.Request(id, support));
	}

	@Override protected void init() {
		int x = width / 2, y = height / 2 + 14;
		addRenderableWidget(Button.builder(Component.literal("찬성"), b -> cast(true))
				.bounds(x - 104, y, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("반대"), b -> cast(false))
				.bounds(x + 4, y, 100, 20).build());
	}

	private void cast(boolean support) {
		if (state != null && state.canVote()) send(state.id(), support);
		onClose();
	}

	@Override public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		if (state == null) return;
		int x = width / 2, y = height / 2;
		long seconds = Math.max(0, (deadline - System.nanoTime() + 999_999_999L) / 1_000_000_000L);
		graphics.centeredText(font, title, x, y - 48, 0xffff6666);
		graphics.centeredText(font, Component.literal(state.proposer() + " 님이 도전 포기를 제안했습니다."),
				x, y - 28, 0xffffffff);
		graphics.centeredText(font, Component.literal("찬성 " + state.yes() + " / 필요 " + state.needed()
				+ "   ·   " + seconds + "초 남음"), x, y - 10, 0xffffdd88);
		graphics.centeredText(font, Component.literal("ESC로 닫아도 팀 화면에서 다시 투표할 수 있습니다."),
				x, y + 46, 0xffcccccc);
	}

	@Override public boolean isPauseScreen() { return false; }
}
