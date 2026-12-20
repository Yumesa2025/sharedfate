package com.sharedfate.ops;

/**
 * 운영(대풍) 모드의 전역 상태.
 * ops 설정(config/sharedfate-ops.json)을 읽는 쪽이 서버 시작 때 채우고, 다른 모듈은 읽기만 한다.
 * 약속서: docs/대풍-연동-약속서.md
 */
public final class OpsMode {
	/** 운영 모드가 켜져 있는지. 꺼져 있으면 SharedFate 는 예전과 똑같이 동작해야 한다. */
	public static volatile boolean enabled = false;
	/** 클라이언트 판 문자열을 서버와 정확히 비교해 거절할지. */
	public static volatile boolean requireExactVersion = false;

	private OpsMode() {
	}
}
