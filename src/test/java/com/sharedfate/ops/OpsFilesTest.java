package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.sharedfate.TestBootstrap;
import com.sharedfate.team.TeamCreationSettings;
import com.sharedfate.team.TeamManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class OpsFilesTest {
	@TempDir Path root;
	OpsFiles files;
	static final long NOW = Instant.parse("2026-12-21T09:30:00.000Z").toEpochMilli();
	static final UUID A = UUID.randomUUID(), B = UUID.randomUUID();

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@BeforeEach void setup() throws IOException {
		files = new OpsFiles(root, OpsConfig.load(root), 28);
		Files.createDirectories(files.inbox);
		Files.createDirectories(files.results);
		files.prepare();
	}

	private final java.time.Clock clock = java.time.Clock.fixed(Instant.ofEpochMilli(NOW + 1234), java.time.ZoneOffset.UTC);

	private Path withdraw(String id, String instance) throws IOException {
		Path dir = Files.createDirectories(files.inbox.resolve("withdrawn"));
		return Files.writeString(dir.resolve(id + ".json"), """
				{"schema_version":1,"run_id":"%s","instance":"%s","withdrawn_at":"2026-12-22T09:30:01.204Z",
				"reason":"departure_short","extra":true}
				""".formatted(id, instance));
	}

	@Test void 철회_폴더가_없거나_임시_파일이면_건너뛴다() throws IOException {
		files.pollWithdrawals(null, "v", clock);
		assertFalse(Files.exists(files.inbox.resolve("withdrawn")));
		var file = withdraw("party", "fate1");
		Files.writeString(files.results.resolve("party.json"), "{}");
		var hidden = Files.copy(file, file.resolveSibling(".party.json"));
		var tmp = Files.move(file, file.resolveSibling("party.json.tmp"));
		files.pollWithdrawals(null, "v", clock);
		assertTrue(Files.exists(hidden) && Files.exists(tmp));
		assertFalse(Files.exists(file.resolveSibling("done")));
	}

	@Test void 접수할_때_이미_철회된_배정은_결과를_쓴_뒤_옮긴다() throws IOException {
		var file = withdraw("party", "fate1");
		files.pollWithdrawals(null, "v", clock);
		assertTrue(Files.exists(file));
		var run = files.newRun(accept(1, null), 0, NOW);
		files.pollWithdrawals(run, "v", clock);
		assertEquals("withdrawn", run.result.cancel_reason());
		assertEquals(OpsRun.timestamp(clock.millis()), run.result.ended_at());
		assertTrue(Files.exists(file));
		OpsFiles.write(files.results.resolve("party.json"), run.result, true);
		files.pollWithdrawals(run, "v", clock);
		assertTrue(Files.exists(file.resolveSibling("done/party.json")));
		assertFalse(Files.exists(file));
	}

	@Test void 잘못된_철회는_남기고_다시_읽는다() throws IOException {
		var run = files.newRun(accept(1, null), 0, NOW);
		var file = withdraw("party", "other");
		files.pollWithdrawals(run, "v", clock);
		assertNull(run.result);
		assertTrue(Files.exists(file));
		for (String text : List.of("{", "{\"instance\":\"fate1\"}")) {
			Files.writeString(file, text);
			files.pollWithdrawals(run, "v", clock);
			assertNull(run.result);
			assertTrue(Files.exists(file));
		}
		withdraw("party", "fate1");
		files.pollWithdrawals(run, "v", clock);
		assertEquals("withdrawn", run.result.cancel_reason());
	}

	@Test void 시작한_회차와_이미_처리한_배정은_철회만_옮긴다() throws IOException {
		var run = files.newRun(accept(1, null), 0, NOW);
		run.start(Map.of(run.assignment.members().getFirst(), "a"), NOW);
		var file = withdraw("party", "fate1");
		var unknown = withdraw("unknown", "fate1");
		Files.writeString(files.results.resolve("old.json"), "{}");
		Files.writeString(files.inbox.resolve("done/d.json"), "{}");
		Files.writeString(files.inbox.resolve("rejected/r.json"), "{}");
		for (String id : List.of("old", "d", "r")) withdraw(id, "fate1");
		files.pollWithdrawals(run, "v", clock);
		assertTrue(Files.exists(unknown));
		assertNull(run.result);
		Path done = file.resolveSibling("done");
		for (String id : List.of("party", "old", "d", "r")) assertTrue(Files.exists(done.resolve(id + ".json")));
		withdraw("party", "fate1");
		files.pollWithdrawals(run, "v", clock);
		try (var paths = Files.list(done)) {
			assertTrue(paths.anyMatch(path -> path.getFileName().toString().matches("[a-f0-9-]{36}-party[.]json")));
		}
		assertFalse(Files.exists(file));
	}

	@Test void observerRequiresOpsModeAndListedId() {
		var saved = OpsMode.observers;
		var assigned = OpsMode.assigned;
		boolean enabled = OpsMode.enabled;
		try {
			OpsMode.observers = Set.of(A);
			OpsMode.assigned = Set.of();
			OpsMode.enabled = false;
			assertFalse(OpsMode.isObserver(A));
			OpsMode.enabled = true;
			assertTrue(OpsMode.isObserver(A));
			assertFalse(OpsMode.isObserver(B));
			OpsMode.assigned = Set.of(A);
			assertFalse(OpsMode.isObserver(A));
		} finally {
			OpsMode.observers = saved;
			OpsMode.assigned = assigned;
			OpsMode.enabled = enabled;
		}
	}

	@Test void onlyNewlyAssignedObserversReconnect() {
		var saved = OpsMode.observers;
		var assigned = OpsMode.assigned;
		boolean enabled = OpsMode.enabled;
		try {
			OpsMode.enabled = true;
			OpsMode.observers = Set.of(A, B);
			OpsMode.assigned = Set.of();
			var members = Set.of(A, UUID.randomUUID());
			assertEquals(List.of(A), OpsMode.updateAssignment(members));
			assertTrue(OpsMode.isObserver(B));
			assertFalse(OpsMode.isObserver(A));
			assertTrue(OpsMode.updateAssignment(members).isEmpty());
		} finally {
			OpsMode.observers = saved;
			OpsMode.assigned = assigned;
			OpsMode.enabled = enabled;
		}
	}

	@Test void observerConfig() throws IOException {
		assertFalse(OpsConfig.load(root).observerIds.contains(A));
		var path = root.resolve("config/sharedfate-ops.json");
		Files.writeString(path, """
				{"enabled":true,"observers":[]}
				""");
		assertFalse(OpsConfig.load(root).observerIds.contains(A));
		Files.writeString(path, """
				{"enabled":true,"observers":["bad","1-2-3-4-5","%s",null,123]}
				""".formatted(A));
		var config = OpsConfig.load(root);
		assertTrue(config.observerIds.contains(A));
		assertFalse(config.observerIds.contains(B));
	}

	@Test void assignedObserverParticipatesInVoteAndResult() throws IOException {
		Files.writeString(root.resolve("config/sharedfate-ops.json"), """
				{"enabled":true,"observers":["%s"]}
				""".formatted(A));
		files = new OpsFiles(root, OpsConfig.load(root), 28);
		Files.writeString(files.inbox.resolve("a.json"), valid("a", 0).toString());
		var assignment = files.poll(NOW, 2, true);
		assertEquals(List.of(A, B), assignment.members());
		var run = files.newRun(assignment, 1, NOW);
		run.start(Map.of(A, "Observer", B, "Player"), NOW);
		assertEquals(List.of(A, B), run.started);
		assertTrue(OpsServer.canAbandon(run, A));
		assertTrue(OpsServer.canAbandon(run, B));
		var status = OpsRun.status(run, false, "s", "v", NOW, true, files.runOptions);
		assertEquals(List.of(A, B), status.members());
		run.depart(A, NOW);
		run.depart(B, NOW);
		run.finish("s", "v", "abandoned", NOW, null, 0, null, List.of());
		assertTrue(OpsConfig.JSON.toJson(run.result).contains(A.toString()));
		assertFalse(run.result.returnPlayers());
		assertTrue(run.result.returnPlayers(true));
	}

	JsonObject valid(String id, long age) {
		return OpsConfig.JSON.toJsonTree(Map.of("schema_version", 1, "run_id", id, "instance", "fate1",
				"created_at", OpsRun.timestamp(NOW - age), "members", List.of(A, B), "extra", true)).getAsJsonObject();
	}

	@Test void 운영_번호는_설치_기동과_취소를_건너뛴다() throws IOException {
		var assignment = new OpsFiles.Assignment("run", NOW, List.of(A), OpsOptions.defaults(20));
		var cancelled = files.newRun(assignment, 1, NOW);
		cancelled.finish("s", "v", "cancelled", NOW, null, 0, null, List.of());
		assertNull(cancelled.result.sharedfate_run_number());
		var run = files.newRun(new OpsFiles.Assignment("next", NOW, List.of(A), OpsOptions.defaults(20)), 1, NOW);
		run.start(Map.of(A, "Steve"), NOW);
		files.commitNumber(run);
		files.commitNumber(run);
		run.finish("s", "v", "wipe", NOW, null, 1, 1L, List.of());
		assertEquals(1, run.result.sharedfate_run_number());
		assertEquals(2, run.number);
		var restored = new OpsFiles(root, OpsConfig.load(root), 28);
		assertEquals(2, restored.newRun(assignment, 2, NOW).resultNumber);
	}

	@Test void 화이트리스트를_다시_켜면_배정_대기로_복귀한다() {
		var availability = new OpsServer.Availability();
		assertTrue(availability.update(false));
		assertFalse(availability.update(false));
		assertEquals("unavailable", OpsRun.status(null, false, "s", "v", NOW, availability.ready, files.runOptions).state());
		assertTrue(availability.update(true));
		assertEquals("idle", OpsRun.status(null, false, "s", "v", NOW, availability.ready, files.runOptions).state());
	}

	@Test void 종료_유예_기본값과_범위() throws Exception {
		var path = root.resolve("config/sharedfate-ops.json");
		Files.writeString(path, "{}");
		assertEquals(10, OpsConfig.load(root).endGraceSeconds);
		for (int seconds : new int[]{-1, 0, 10, 60, 61}) {
			Files.writeString(path, "{\"endGraceSeconds\":" + seconds + "}");
			if (seconds < 0 || seconds > 60) assertThrows(IOException.class, () -> OpsConfig.load(root));
			else assertEquals(seconds, OpsConfig.load(root).endGraceSeconds);
		}
	}

	@Test void 전멸_처치_투표는_결과_유예_복귀_표식_순서로_끝난다() throws Exception {
		for (String outcome : List.of("wipe", "clear", "vote")) 종료확인(outcome, 10, false);
	}

	@Test void 오프라인과_유예_비활성화는_즉시_처리한다() throws Exception {
		종료확인("offline", 10, false);
		종료확인("wipe", 0, false);
	}

	@Test void 유예_중_정지하면_남은_시간과_복귀를_건너뛴다() throws Exception {
		종료확인("wipe", 60, true);
	}

	private void 종료확인(String reason, int seconds, boolean stop) throws Exception {
		var config = new OpsConfig();
		config.endGraceSeconds = seconds;
		long[] now = {0};
		var timers = new OpsTimers(() -> now[0], config);
		var server = Files.createDirectory(root.resolve(reason));
		var world = Files.createDirectory(server.resolve("world"));
		var marker = com.sharedfate.sync.WorldResetCoordinator.markerFile(server);
		var run = new OpsRun(new OpsFiles.Assignment(reason, 0, List.of(A), OpsOptions.defaults(20)), 1, 0);
		run.start(Map.of(A, "Steve"), 1000);
		run.combat(A, 3, true);
		boolean offline = reason.equals("offline");
		var vote = reason.equals("vote") ? new OpsRun.Abandon("vote", A, List.of(A), List.of(), 1, 1) : null;
		run.finish("s", "v", offline || vote != null ? "abandoned" : reason, 2000, null, 0, null, List.of(), false, vote);
		var claimed = files.inbox.resolve("claimed/" + reason + ".json");
		Files.writeString(claimed, "{}");
		var result = files.results.resolve(reason + ".json");
		OpsFiles.write(result, run.result, true);
		String saved = Files.readString(result);
		var events = new ArrayList<Integer>();
		java.util.function.IntConsumer countdown = left -> {
			assertTrue(Files.exists(result) && Files.exists(claimed) && Files.notExists(marker));
			events.add(left);
		};
		Runnable connect = () -> {
			assertTrue(Files.exists(claimed) && Files.notExists(marker));
			events.add(0);
		};
		if (!offline && seconds > 0) {
			for (int i = 0; i < (stop ? 1 : seconds); i++) {
				for (int j = 0; j < 2; j++) {
					assertFalse(OpsServer.finishPublished(files, run.result, timers, server, world,
							false, false, false, countdown, connect));
					now[0] += 500_000_000L;
				}
				assertEquals(i + 1, events.size());
				assertEquals(seconds - i, events.getLast());
				run.combat(A, 20, true);
				assertEquals(3.0, run.dealt.get(A));
				assertEquals(1, run.kills.get(A));
			}
		}
		if (!stop && !offline) {
			assertFalse(OpsServer.finishPublished(files, run.result, timers, server, world,
					false, false, false, countdown, connect));
			assertEquals(0, events.getLast());
			assertTrue(Files.notExists(marker));
			now[0] += 10_000_000_000L;
		}
		assertTrue(OpsServer.finishPublished(files, run.result, timers, server, world,
				stop, false, false, countdown, connect));
		assertEquals(stop || offline ? 0 : 1, Collections.frequency(events, 0));
		assertTrue(Files.notExists(claimed) && Files.exists(files.inbox.resolve("done/" + reason + ".json")));
		assertEquals(List.of("sharedfate-world-reset-v2", world.toString(), reason), Files.readAllLines(marker));
		assertEquals(saved, Files.readString(result));
		try (var results = Files.list(files.results)) {
			assertEquals(1, results.filter(path -> path.getFileName().toString().startsWith(reason)).count());
		}
	}

	@Test void 기본값과_상대경로() throws IOException {
		var config = OpsConfig.load(root);
		assertFalse(config.enabled);
		assertTrue(config.requireExactVersion && config.voiceGroups);
		assertTrue(OpsConfig.voiceGroupsEnabled());
		Files.writeString(root.resolve("config/sharedfate-ops.json"), "{\"voiceGroups\":false}");
		assertTrue(OpsConfig.voiceGroupsEnabled());
		OpsConfig.load(root);
		assertFalse(OpsConfig.voiceGroupsEnabled());
		assertFalse(config.testCommands);
		assertNull(config.profilesFile);
		var defaults = OpsConfig.JSON.toJsonTree(config).getAsJsonObject();
		assertTrue(defaults.getAsJsonArray("observers").isEmpty());
		assertEquals(18, defaults.size());
		assertEquals(10, defaults.get("endGraceSeconds").getAsInt());
		assertEquals(root.resolve("daepoong/assign"), files.inbox);
		assertEquals(root.resolve("daepoong/results"), files.results);
		assertEquals(root.resolve("daepoong/status.json"), files.status);
		config.statusFile = "missing/status.json";
		assertThrows(NoSuchFileException.class, () -> new OpsFiles(root, config, 28).prepare());
		assertTrue(Files.notExists(root.resolve("missing")));
	}

	@Test void 가장_이른_배정만_원문_그대로_옮기고_재시작한다() throws IOException {
		String old = valid("z", 600000).toString();
		Files.writeString(files.inbox.resolve("z.json"), old);
		Files.writeString(files.inbox.resolve("a.json"), valid("a", 0).toString());
		Files.writeString(files.inbox.resolve(".a.json"), "...");
		Files.writeString(files.inbox.resolve("a.json.tmp"), "...");
		var first = files.poll(NOW, 3, true);
		assertEquals("z", first.id());
		assertEquals(List.of(A, B), first.members());
		assertEquals(first, files.claimed());
		assertTrue(Files.exists(files.inbox.resolve("a.json")));
		files.done(first.id());
		assertEquals(old, Files.readString(files.inbox.resolve("done/z.json")));
		assertNull(files.claimed());
		assertEquals("a", files.poll(NOW, 3, true).id());
		assertTrue(Files.exists(files.inbox.resolve(".a.json")));
		assertTrue(Files.exists(files.inbox.resolve("a.json.tmp")));
	}

	void rejected(String id, String raw, int max, String code) throws IOException {
		Files.writeString(files.inbox.resolve(id + ".json"), raw);
		assertNull(files.poll(NOW, max, true));
		Path rejected = files.inbox.resolve("rejected/" + id + ".json");
		assertEquals(raw, Files.readString(rejected));
		assertFalse(Files.exists(Path.of(rejected + ".reason.txt")));
		var reason = reason(rejected);
		assertEquals(1, reason.get("schema_version").getAsInt());
		assertEquals(id.equals("other") ? "mismatch" : id, reason.get("run_id").getAsString());
		assertEquals(code, reason.get("code").getAsString());
		assertEquals(OpsRun.timestamp(NOW), reason.get("rejected_at").getAsString());
		assertTrue(reason.get("message").getAsString().matches(".*[가-힣].*"));
	}

	JsonObject reason(Path path) throws IOException {
		var json = OpsConfig.JSON.fromJson(Files.readString(Path.of(path + ".reason.json")), JsonObject.class);
		assertEquals(path.getFileName().toString(), json.get("file").getAsString());
		return json;
	}

	@Test void 사유를_쓰지_못하면_배정을_옮기지_않는다() throws IOException {
		Path path = Files.writeString(files.inbox.resolve("bad.json"), "{");
		Files.createDirectory(files.inbox.resolve("rejected/.bad.json.reason.json.tmp"));
		assertThrows(IOException.class, () -> files.poll(NOW, 3, true));
		assertTrue(Files.exists(path));
		assertFalse(Files.exists(files.inbox.resolve("rejected/bad.json")));
	}

	@Test void 네_명_배정을_접수하고_재시작_뒤에도_이어받는다() throws IOException {
		var members = List.of(A, B, UUID.randomUUID(), UUID.randomUUID());
		var data = valid("four", 0);
		data.add("members", OpsConfig.JSON.toJsonTree(members));
		OpsFiles.write(files.inbox.resolve("four.json"), data, false);
		var assignment = files.poll(NOW, 4, true);
		assertNotNull(assignment);
		assertEquals(members, assignment.members());
		assertEquals(assignment, new OpsFiles(root, OpsConfig.load(root), 28).claimed());
	}

	@Test void 설정이_다섯_명을_허용해도_운영_상한을_넘으면_거절한다() throws IOException {
		var data = valid("five", 0);
		data.add("members", OpsConfig.JSON.toJsonTree(List.of(A, B, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())));
		rejected("five", data.toString(), 5, "member_count");
	}

	@Test void 거절_사유와_경계() throws IOException {
		rejected("missing", "{}", 3, "parse_error");
		rejected("json", "{", 3, "parse_error");
		rejected("bom", "\uFEFF" + valid("bom", 0), 3, "parse_error");
		rejected("invalid.id", valid("invalid.id", 0).toString(), 3, "bad_run_id");
		rejected("other", valid("mismatch", 0).toString(), 3, "run_id_mismatch");
		rejected("expired", valid("expired", 600001).toString(), 3, "expired");
		assertTrue(Files.readString(files.inbox.resolve("rejected/expired.json.reason.json")).contains("600초"));
		rejected("limit", valid("limit", 0).toString(), 1, "member_count");
		var codes = List.of("schema_version", "parse_error", "instance_mismatch", "parse_error", "parse_error",
				"member_count", "bad_member", "bad_member", "member_count");
		int n = 0;
		for (Object value : List.of(3, "1", "fate2", "2026-12-21T09:30:00+00:00", "badZ",
				List.of(), List.of(A, A), List.of("1-1-1-1-1"), List.of(A, B, UUID.randomUUID(), UUID.randomUUID()))) {
			String id = "test" + n++;
			var data = valid(id, 0);
			data.add(n <= 2 ? "schema_version" : n == 3 ? "instance" : n <= 5 ? "created_at" : "members",
					OpsConfig.JSON.toJsonTree(value));
			rejected(id, data.toString(), 3, codes.get(n - 1));
		}
	}

	@Test void 이미_쓴_배정과_거절_기록은_남긴다() throws IOException {
		for (String id : List.of("claimed", "done", "results")) {
			Path dir = id.equals("results") ? files.results : files.inbox.resolve(id);
			Files.writeString(dir.resolve(id + ".json"), "old");
			rejected(id, valid(id, 0).toString(), 3, "duplicate_run_id");
			assertEquals("old", Files.readString(dir.resolve(id + ".json")));
		}
		rejected("again", "bad", 3, "parse_error");
		Files.writeString(files.inbox.resolve("again.json"), valid("again", 0).toString());
		assertNull(files.poll(NOW, 3, true));
		assertEquals("bad", Files.readString(files.inbox.resolve("rejected/again.json")));
		try (var paths = Files.list(files.inbox.resolve("rejected"))) {
			Path renamed = paths.filter(path -> path.toString().endsWith("-again.json")).findFirst().orElseThrow();
			assertEquals("duplicate_run_id", reason(renamed).get("code").getAsString());
			assertEquals("again", reason(renamed).get("run_id").getAsString());
		}
	}

	@Test void 기존_권한은_그대로_두고_그룹_읽기만_더한다() {
		var permissions = PosixFilePermission.values();
		for (int mask = 0; mask < (1 << permissions.length); mask++) {
			var original = EnumSet.noneOf(PosixFilePermission.class);
			for (int i = 0; i < permissions.length; i++) {
				if ((mask & (1 << i)) != 0) original.add(permissions[i]);
			}
			var expected = original.clone();
			expected.add(PosixFilePermission.GROUP_READ);
			assertEquals(expected, OpsFiles.withGroupRead(Set.copyOf(original)));
		}
	}

	@Test void 남은_임시_파일도_다시_쓰고_POSIX에서만_그룹_읽기를_더한다() throws IOException {
		Path target = files.results.resolve("retry.json");
		Path tmp = Files.writeString(target.resolveSibling(".retry.json.tmp"), "previous data");
		boolean posix = Files.getFileStore(tmp).supportsFileAttributeView(PosixFileAttributeView.class);
		if (posix) Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
		OpsFiles.write(target, 42, true);
		assertEquals("42", Files.readString(target));
		assertFalse(Files.exists(tmp));
		if (posix) assertEquals(PosixFilePermissions.fromString("rw-r-----"), Files.getPosixFilePermissions(target));
	}

	@Test void 결과는_한번만_상태는_갱신() throws IOException {
		Path path = files.results.resolve("r.json");
		OpsFiles.write(path, Map.of("run_id", "r"), true);
		assertThrows(FileAlreadyExistsException.class, () -> OpsFiles.write(path, "bad", true));
		assertTrue(Files.readString(path).contains("run_id"));
		assertFalse(Files.exists(path.resolveSibling(".r.json.tmp")));
		OpsFiles.write(files.status, OpsRun.status(null, false, "fate1", "v", NOW, true, files.runOptions), false);
		Path old = Files.createLink(root.resolve("old.json"), files.status);
		OpsFiles.write(files.status, OpsRun.status(null, false, "fate1", "v", NOW + 30000, true, files.runOptions), false);
		assertFalse(Files.isSameFile(old, files.status));
		assertTrue(Files.readString(old).contains(OpsRun.timestamp(NOW)));
		var status = OpsConfig.JSON.fromJson(Files.readString(files.status), JsonObject.class);
		assertTrue(status.get("run_id").isJsonNull());
		assertEquals(10, status.size());
		assertEquals(1, status.get("schema_version").getAsInt());
		assertEquals(OpsConfig.JSON.toJsonTree(files.runOptions), status.get("run_options"));
		assertEquals(28, status.getAsJsonArray("run_options").get(1).getAsJsonObject().get("default").getAsInt());
		assertTrue(status.get("started_at").isJsonNull());
		assertTrue(status.getAsJsonArray("started_members").isEmpty());
		assertFalse(Files.exists(files.status.resolveSibling(".status.json.tmp")));
		assertEquals("2026-12-21T09:30:30.000Z", status.get("updated_at").getAsString());
	}

	@Test void 설정_오류와_진행_중에는_배정을_보존한다() throws IOException {
		Path file = files.inbox.resolve("next.json");
		Files.writeString(file, valid("next", 0).toString());
		assertTrue(files.hasPending());
		assertNull(files.poll(NOW, 3, false));
		assertTrue(Files.exists(file));
		assertEquals("unavailable", OpsRun.status(null, false, "s", "v", NOW, false, files.runOptions).state());
		assertEquals("next", files.poll(NOW, 3, true).id());
		assertFalse(files.hasPending());
	}

	private OpsFiles.Assignment accept(int version, String options) throws IOException {
		var data = valid("party", 0);
		data.addProperty("schema_version", version);
		if (options != null) data.add("options", OpsConfig.JSON.fromJson(options, JsonObject.class));
		OpsFiles.write(files.inbox.resolve("party.json"), data, false);
		return files.poll(NOW, 3, true);
	}

	@Test void 이전_배정과_새_배정의_기본값() throws IOException {
		for (int version : List.of(1, 2)) {
			assertEquals(TeamCreationSettings.defaults(28).withDragonTrials(true), accept(version, null).options());
			Files.delete(files.inbox.resolve("claimed/party.json"));
		}
		assertFalse(TeamCreationSettings.defaults(28).dragonTrialsEnabled());
	}

	@Test void 일부_옵션은_재시작과_취소_뒤에도_처음_기본값을_쓴다() throws IOException {
		var assignment = accept(2, "{\"reroll_count\":0}");
		var run = files.newRun(assignment, 1, NOW);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		assertEquals(assignment, restored.assignment);
		var claimed = new OpsFiles(root, OpsConfig.load(root), 32).claimed();
		assertTrue(restored.matches(claimed));
		restored.upgrade(claimed);
		restored.finish("s", "v", "cancelled", NOW + 90000, null, 0, null, List.of());
		assertEquals(1, restored.result.schema_version());
		assertEquals(8, restored.result.options().size());
		assertEquals(28, restored.result.options().get("max_health").getAsInt());
		assertEquals(0, restored.result.options().get("reroll_count").getAsInt());
		assertEquals(0, restored.result.rerolls_used());
	}

	@Test void 모든_옵션이_팀과_결과에_반영된다() throws IOException {
		String raw = """
				{"perks":false,"max_health":40,"dragon_trials":false,"difficulty_escalation":true,
				 "position_swap_minutes":30,"reroll_count":15,"damage_alert":true,"death_alert":true}
				""";
		var assignment = accept(2, raw);
		var manager = new TeamManager();
		manager.replaceAssignment(assignment.members(), assignment.options());
		var state = manager.stateOf(A);
		assertFalse(state.perksEnabled);
		assertEquals(40, state.health);
		assertFalse(state.dragonTrialsEnabled);
		assertTrue(state.difficultyEscalationEnabled);
		assertEquals(30, state.positionSwapIntervalMinutes());
		assertEquals(15, state.rerollsRemaining);
		assertTrue(state.damageAlertEnabled);
		assertTrue(state.deathAlertEnabled);
		var run = files.newRun(assignment, 1, NOW);
		run.start(Map.of(A, "A"), NOW);
		run.finish("s", "v", "clear", NOW + 1, null, 1, 0L, List.of());
		assertEquals(OpsConfig.JSON.fromJson(raw, JsonObject.class), run.result.options());
	}

	@Test void 상태의_옵션_표와_배정_검사가_일치한다() throws IOException {
		var table = files.runOptions;
		assertEquals(8, table.size());
		for (var option : table) {
			var json = OpsConfig.JSON.toJsonTree(option).getAsJsonObject();
			assertTrue(json.get("choices").isJsonNull());
			assertFalse(option.label_ko().isBlank());
			assertFalse(option.desc_ko().isBlank());
			if ("bool".equals(option.type())) {
				assertTrue(json.get("min").isJsonNull() && json.get("max").isJsonNull());
				assertTrue(json.getAsJsonPrimitive("default").isBoolean());
				continue;
			}
			assertEquals("int", option.type());
			for (int value : List.of(option.min(), option.max())) {
				var a = accept(2, "{\"" + option.key() + "\":" + value + "}");
				assertEquals(value, OpsOptions.values(a.options()).get(option.key()).getAsInt());
				Files.delete(files.inbox.resolve("claimed/party.json"));
			}
		}
		assertEquals(1, accept(2, "{\"position_swap_minutes\":1}").options().swapIntervalMinutes());
	}

	@Test void 잘못된_옵션은_사유와_함께_거절한다() throws IOException {
		var old = valid("old", 0);
		old.add("options", new JsonObject());
		rejected("old", old.toString(), 3, "bad_options");
		old.addProperty("schema_version", 3);
		old.addProperty("run_id", "future");
		rejected("future", old.toString(), 3, "schema_version");
		int n = 0;
		for (String raw : List.of("null", "[]", "true", "{\"unknown\":1}", "{\"perks\":\"true\"}",
				"{\"damage_alert\":null}", "{\"death_alert\":0}", "{\"max_health\":\"20\"}",
				"{\"max_health\":20.5}", "{\"max_health\":20.0}", "{\"max_health\":2e1}",
				"{\"max_health\":19}", "{\"max_health\":41}", "{\"position_swap_minutes\":-1}",
				"{\"position_swap_minutes\":31}", "{\"reroll_count\":16}", "{\"reroll_count\":-1}",
				"{\"reroll_count\":4294967296}")) {
			String id = "bad" + n++;
			var data = valid(id, 0);
			data.addProperty("schema_version", 2);
			data.add("options", OpsConfig.JSON.fromJson(raw, com.google.gson.JsonElement.class));
			rejected(id, data.toString(), 3, "bad_options");
		}
	}

	@Test void 약속서의_배정과_상태_결과_예시가_코드와_일치한다() throws IOException {
		String doc = Files.readString(Path.of("docs/대풍-연동-약속서.md")).replace("\r\n", "\n");
		var examples = java.util.regex.Pattern.compile("(?s)```json\n(.*?)\n```").matcher(doc);
		Set<String> checked = new HashSet<>();
		while (examples.find()) {
			var data = OpsConfig.JSON.fromJson(examples.group(1), JsonObject.class);
			if (data.has("run_options")) {
				assertEquals(1, data.get("schema_version").getAsInt());
				assertEquals(OpsConfig.JSON.toJsonTree(OpsOptions.table(OpsOptions.defaults(20))), data.get("run_options"));
				checked.add("status");
			} else if (data.has("outcome")) {
				var result = OpsConfig.JSON.fromJson(data, OpsRun.Result.class);
				assertEquals(1, result.schema_version());
				assertEquals(8, result.options().size());
				assertEquals(data, OpsConfig.JSON.toJsonTree(result));
				checked.add("result");
			} else if (data.has("members") && data.has("created_at")) {
				String name = data.get("run_id").getAsString() + ".json";
				OpsFiles.write(files.inbox.resolve(name), data, false);
				var assignment = files.poll(Instant.parse(data.get("created_at").getAsString()).toEpochMilli(), 3, true);
				assertNotNull(assignment);
				checked.add("assignment" + data.get("schema_version").getAsInt());
				Files.delete(files.inbox.resolve("claimed").resolve(name));
			}
		}
		assertTrue(checked.containsAll(List.of("assignment1", "assignment2", "status", "result")));
	}

	@Test void 운영_기본_체력은_반올림한_뒤_배정_범위로_접는다() throws IOException {
		for (var sample : Map.of(10.0, 20, 60.0, 40, 20.5, 21, 20.4999999, 20, 30.0, 30).entrySet()) {
			files = new OpsFiles(root, OpsConfig.load(root), sample.getKey());
			var health = files.runOptions.stream().filter(row -> row.key().equals("max_health")).findFirst().orElseThrow();
			assertEquals(sample.getValue().toString(), health.initial().toString());
			assertEquals(sample.getValue().floatValue(), accept(1, null).options().maxHealth());
			Files.delete(files.inbox.resolve("claimed/party.json"));
			assertEquals(files.defaults, OpsOptions.resolve(files.runOptions, OpsOptions.values(files.defaults)));
		}
	}
}
