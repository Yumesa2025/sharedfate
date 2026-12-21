package com.sharedfate.ops;

import java.util.function.LongSupplier;

final class OpsTimers {
	private final LongSupplier nanos;
	private final OpsConfig config;
	private final long accepted;
	private Long firstArrival, emptySince, sent;

	OpsTimers(LongSupplier nanos, OpsConfig config) {
		this.nanos = nanos;
		this.config = config;
		accepted = nanos.getAsLong();
	}

	private boolean elapsed(long since, int seconds) {
		return nanos.getAsLong() - since >= seconds * 1_000_000_000L;
	}

	void arrive() {
		if (firstArrival == null) firstArrival = nanos.getAsLong();
		emptySince = null;
	}

	boolean start(int present, int assigned) {
		return present > 0 && (present == assigned || firstArrival != null
				&& elapsed(firstArrival, config.arrivalWaitSeconds));
	}

	boolean cancel(int present) {
		return firstArrival == null ? elapsed(accepted, config.noShowCancelSeconds)
				: present == 0 && elapsed(firstArrival, config.arrivalWaitSeconds);
	}

	void empty() {
		if (emptySince == null) emptySince = nanos.getAsLong();
	}

	boolean abandoned() {
		return emptySince != null && elapsed(emptySince, config.abandonSeconds);
	}

	private Long graceStart;
	private int displayed;

	boolean connected() { return sent != null; }

	boolean inGrace() {
		return graceStart != null && sent == null;
	}

	// 결과를 쓴 뒤에만 호출한다. 유예와 전송 뒤 대기는 별개다.
	boolean readyToFinish(OpsRun.Result result, boolean observer, boolean empty,
			java.util.function.IntConsumer countdown, Runnable connect) {
		if (sent == null) {
			if (!result.returnPlayers(observer)) return true;
			if (result.grace() && config.endGraceSeconds > 0) {
				long now = nanos.getAsLong();
				if (graceStart == null) graceStart = now;
				long left = config.endGraceSeconds - (now - graceStart) / 1_000_000_000L;
				if (left > 0) {
					if (displayed != left) countdown.accept((int) left);
					displayed = (int) left;
					return false;
				}
			}
			connect.run();
			sent();
		}
		return canStop(empty);
	}

	void sent() { sent = nanos.getAsLong(); }

	boolean canStop(boolean empty) {
		return empty || sent != null && elapsed(sent, config.leaveToLiveWaitSeconds);
	}
}
