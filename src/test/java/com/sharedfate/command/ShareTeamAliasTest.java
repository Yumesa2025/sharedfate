package com.sharedfate.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import com.sharedfate.TestBootstrap;
import com.sharedfate.ops.OpsMode;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.commands.CommandSource;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.sharedfate.config.SharedFateConfig;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /st} 별칭.
 *
 * <p>명령을 <b>실행</b>하려면 서버와 {@code CommandSourceStack} 이 있어야 해서 단위 시험으로는
 * 닿지 않는다. 대신 브리가디어가 실제로 보는 <b>트리 모양</b>을 확인한다. 별칭이 깨지는 길은
 * 셋뿐이고 셋 다 여기서 잡힌다 — 노드가 아예 없거나, {@code redirect} 가 엉뚱한 곳을
 * 가리키거나, 인자 없는 실행({@code command})을 안 물려받는 경우다.
 */
class ShareTeamAliasTest {
	private CommandDispatcher<CommandSourceStack> dispatcher;

	@BeforeAll
	static void bootstrap() {
		TestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		dispatcher = new CommandDispatcher<>();
		ShareTeamCommand.register(dispatcher, new SharedFateConfig());
	}

	@Test
	void 일반과_운영_모두_초기화는_권한_2부터_증강_시험은_권한_4부터_파싱한다() {
		boolean previous = OpsMode.enabled;
		try {
			for (boolean ops : new boolean[]{false, true}) {
				OpsMode.enabled = ops;
				setUp();
				for (var level : new LevelBasedPermissionSet[]{LevelBasedPermissionSet.ALL,
						LevelBasedPermissionSet.MODERATOR, LevelBasedPermissionSet.GAMEMASTER,
						LevelBasedPermissionSet.ADMIN, LevelBasedPermissionSet.OWNER}) {
					var source = new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO,
							null, level, Component.literal("시험"), null);
					boolean canTest = level == LevelBasedPermissionSet.OWNER;
					boolean canReset = level == LevelBasedPermissionSet.GAMEMASTER
							|| level == LevelBasedPermissionSet.ADMIN || level == LevelBasedPermissionSet.OWNER;
					var root = dispatcher.getRoot().getChild("shareteam");
					assertEquals(canTest, root.getChild("perktest").canUse(source), "perktest");
					for (String node : new String[]{"reset", "yes", "수락"}) {
						assertEquals(canReset, root.getChild(node).canUse(source), node);
					}
					for (String command : new String[]{"shareteam reset", "shareteam yes", "st 수락", "yes", "수락"}) {
						assertEquals(canReset, !dispatcher.parse(command, source).getReader().canRead(), command);
					}
					for (String command : new String[]{"shareteam perktest clear confirm", "st perktest status"}) {
						assertEquals(canTest, !dispatcher.parse(command, source).getReader().canRead(), command);
					}
				}
			}
		} finally {
			OpsMode.enabled = previous;
		}
	}

	@Test
	void 한글_포기_명령은_전송과_자동완성_뒤_원래_명령과_같은_함수를_실행한다() throws Exception {
		boolean previous = OpsMode.enabled;
		try {
			OpsMode.enabled = true;
			setUp();
		} finally {
			OpsMode.enabled = previous;
		}
		var source = new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null,
				PermissionSet.NO_PERMISSIONS, Component.literal("시험"), null);
		for (String[] pair : new String[][]{{"포기", ""}, {"포기 찬성", " yes"}, {"포기 반대", " no"}}) {
			var buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				ServerboundChatCommandPacket.STREAM_CODEC.encode(buffer, new ServerboundChatCommandPacket(pair[0]));
				String command = ServerboundChatCommandPacket.STREAM_CODEC.decode(buffer).command();
				assertEquals(pair[0], command);
				var partial = dispatcher.parse(command.substring(0, command.length() - 1), source);
				assertTrue(dispatcher.getCompletionSuggestions(partial).get().getList().stream()
						.anyMatch(s -> command.endsWith(s.getText())));
				var parsed = dispatcher.parse(command, source);
				assertEquals(0, parsed.getReader().getRemainingLength());
				assertSame(dispatcher.parse("shareteam abandon" + pair[1], source).getContext().getCommand(),
						parsed.getContext().getCommand());
				// 콘솔 출처로 실행해 플레이어 검사까지 도달하는지 본다.
				assertSame(CommandSourceStack.ERROR_NOT_PLAYER,
						assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(parsed)).getType());
			} finally {
				buffer.release();
			}
		}
	}

	private CommandNode<CommandSourceStack> node(String name) {
		return dispatcher.getRoot().getChild(name);
	}

	@Test
	void 별칭_이름은_st_다() {
		assertEquals("st", ShareTeamCommand.ALIAS);
	}

	@Test
	void 두_이름이_모두_등록된다() {
		assertNotNull(node("shareteam"));
		assertNotNull(node("st"));
	}

	@Test
	void 별칭은_원본_트리로_이어진다() {
		assertSame(node("shareteam"), node("st").getRedirect(),
				"redirect 가 원본을 가리켜야 하위 명령이 그대로 통한다");
	}

	@Test
	void 인자_없는_st_도_원본과_똑같이_동작한다() {
		// redirect 는 "뒤에 뭔가 더 붙었을 때"만 쓰인다. 인자 없이 /st 만 친 경우는 이 노드
		// 자신의 command 가 처리하므로, 물려받지 않으면 아무 일도 일어나지 않는다.
		assertNotNull(node("shareteam").getCommand(), "원본이 인자 없이도 동작해야 한다");
		assertSame(node("shareteam").getCommand(), node("st").getCommand(),
				"/st 만 쳐도 /shareteam 과 같은 일을 해야 한다");
	}

	@Test
	void 별칭에는_자식을_달지_않는다() {
		// 브리가디어는 redirect 가 걸린 노드에 자식을 더하는 것을 금지한다. 하위 명령이
		// 늘어도 별칭을 손댈 일이 없어야 한다.
		assertTrue(node("st").getChildren().isEmpty());
	}

	@Test
	void 하위_명령은_원본에만_달려_있다() {
		CommandNode<CommandSourceStack> root = node("shareteam");
		for (String child : new String[] {"create", "invite", "leave", "disband", "start",
				"status", "list", "help", "perk", "perktest", "swap", "health", "difficulty"}) {
			assertNotNull(root.getChild(child), child + " 가지가 있어야 한다");
		}
	}

	/**
	 * 회차 시작은 <b>확인 낱말 없이는 실행되지 않아야</b> 한다.
	 *
	 * <p>아이템이 전부 사라지는 동작이라 {@code disband} 와 같은 모양이어야 한다 — 낱말만 친
	 * 쪽은 안내, {@code confirm} 을 붙인 쪽만 실행이다. 여기서 확인하는 것은 트리 모양뿐이지만,
	 * 실행 가지가 사라지거나 확인 가지가 없어지는 사고는 이걸로 잡힌다.
	 */
	@Test
	void 게임_시작은_confirm_가지를_따로_둔다() {
		CommandNode<CommandSourceStack> start = node("shareteam").getChild("start");
		assertNotNull(start.getCommand(), "확인 낱말 없이 치면 안내가 나와야 한다");
		CommandNode<CommandSourceStack> confirm = start.getChild("confirm");
		assertNotNull(confirm, "확인 가지가 있어야 한다");
		assertNotNull(confirm.getCommand(), "확인 가지가 실제로 실행되어야 한다");
		assertTrue(confirm.getChildren().isEmpty(), "확인 뒤에 더 붙는 것은 없다");
	}

	/** 화면 단추가 보내는 명령이 실제 트리와 어긋나면 단추가 조용히 아무 일도 하지 않는다. */
	@Test
	void 화면_단추가_보내는_명령이_트리에_그대로_있다() {
		String[] words = com.sharedfate.ui.GameStartButton.CONFIRM_COMMAND.split(" ");
		CommandNode<CommandSourceStack> current = node("shareteam");
		for (String word : words) {
			current = current.getChild(word);
			assertNotNull(current, word + " 가지가 있어야 화면 단추가 동작한다");
		}
		assertNotNull(current.getCommand());
	}
}
