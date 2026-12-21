package com.sharedfate.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

class PlayerTextTest {
	// 서버 로그와 파일 오류, 배정 설정 설명은 운영 기록과 상태 파일 계약을 그대로 둔다.
	private static final Pattern INTERNAL = Pattern.compile(
			"SharedFateMod\\.LOGGER\\.\\w+\\([^;]+;|new (?:IOException|IllegalArgumentException)\\([^;]+;");

	@Test
	void 플레이어_문구에_회차가_없다() throws IOException {
		for (String root : new String[]{"src/main", "src/client"}) {
			try (var paths = Files.walk(Path.of(root))) {
				for (Path file : paths.filter(Files::isRegularFile).toList()) {
					String name = file.getFileName().toString();
					if (name.endsWith(".java")) {
						String source = INTERNAL.matcher(Files.readString(file)).replaceAll("");
						for (String line : source.lines().map(String::strip).toList()) {
							if (line.startsWith("//") || line.startsWith("/*") || line.startsWith("*")) continue;
							// 스폰 이동 실패 로그의 원인과 운영 상태 JSON의 옵션 설명.
							if (line.equals("SpawnReturn.send(server, online, \"회차 시작\");")
									|| name.equals("OpsOptions.java") && line.contains("한 회차에 팀이 증강 후보를")) continue;
							assertFalse(line.contains("회차"), file + " " + line);
						}
					} else if (name.endsWith(".json") && (file.getParent().endsWith("lang")
							|| name.equals("fabric.mod.json") || name.equals("sharedfate-perks-default.json"))) {
						for (String line : Files.readAllLines(file)) {
							// 밑줄로 시작하는 키는 설정 작성자에게만 보이는 설명이다.
							if (!line.strip().startsWith("\"_")) assertFalse(line.contains("회차"), file + " " + line);
						}
					}
				}
			}
		}
	}
}
