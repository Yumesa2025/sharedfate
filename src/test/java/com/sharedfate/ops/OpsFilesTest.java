package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.sharedfate.TestBootstrap;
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
		files = new OpsFiles(root, OpsConfig.load(root));
		Files.createDirectories(files.inbox);
		Files.createDirectories(files.results);
		files.prepare();
	}

	JsonObject valid(String id, long age) {
		return OpsConfig.JSON.toJsonTree(Map.of("schema_version", 1, "run_id", id, "instance", "fate1",
				"created_at", OpsRun.timestamp(NOW - age), "members", List.of(A, B), "extra", true)).getAsJsonObject();
	}

	@Test void 운영_번호는_설치_기동과_취소를_건너뛴다() throws IOException {
		var assignment = new OpsFiles.Assignment("run", NOW, List.of(A));
		var cancelled = files.newRun(assignment, 1, NOW);
		cancelled.finish("s", "v", "cancelled", NOW, null, 0, null, List.of());
		assertNull(cancelled.result.sharedfate_run_number());
		var run = files.newRun(new OpsFiles.Assignment("next", NOW, List.of(A)), 1, NOW);
		run.start(Map.of(A, "Steve"), NOW);
		files.commitNumber(run);
		files.commitNumber(run);
		run.finish("s", "v", "wipe", NOW, null, 1, 1L, List.of());
		assertEquals(1, run.result.sharedfate_run_number());
		assertEquals(2, run.number);
		var restored = new OpsFiles(root, OpsConfig.load(root));
		assertEquals(2, restored.newRun(assignment, 2, NOW).resultNumber);
	}

	@Test void 화이트리스트를_다시_켜면_배정_대기로_복귀한다() {
		var availability = new OpsServer.Availability();
		assertTrue(availability.update(false));
		assertFalse(availability.update(false));
		assertEquals("unavailable", OpsRun.status(null, false, "s", "v", NOW, availability.ready).state());
		assertTrue(availability.update(true));
		assertEquals("idle", OpsRun.status(null, false, "s", "v", NOW, availability.ready).state());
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
		assertEquals(15, OpsConfig.JSON.toJsonTree(config).getAsJsonObject().size());
		assertEquals(root.resolve("daepoong/assign"), files.inbox);
		assertEquals(root.resolve("daepoong/results"), files.results);
		assertEquals(root.resolve("daepoong/status.json"), files.status);
		config.statusFile = "missing/status.json";
		assertThrows(NoSuchFileException.class, () -> new OpsFiles(root, config).prepare());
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
		for (Object value : List.of(2, "1", "fate2", "2026-12-21T09:30:00+00:00", "badZ",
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
		OpsFiles.write(files.status, OpsRun.status(null, false, "fate1", "v", NOW), false);
		Path old = Files.createLink(root.resolve("old.json"), files.status);
		OpsFiles.write(files.status, OpsRun.status(null, false, "fate1", "v", NOW + 30000), false);
		assertFalse(Files.isSameFile(old, files.status));
		assertTrue(Files.readString(old).contains(OpsRun.timestamp(NOW)));
		var status = OpsConfig.JSON.fromJson(Files.readString(files.status), JsonObject.class);
		assertTrue(status.get("run_id").isJsonNull());
		assertEquals(9, status.size());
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
		assertEquals("unavailable", OpsRun.status(null, false, "s", "v", NOW, false).state());
		assertEquals("next", files.poll(NOW, 3, true).id());
		assertFalse(files.hasPending());
	}
}
