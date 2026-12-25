package com.krikbuzz.live.scoring;

import java.util.Objects;

public record Delivery(String matchId, String inningsId, long seq, String strikerId, String bowlerId,
		Kind kind, int batRuns) {

	public enum Kind { RUNS, WICKET, WIDE, NO_BALL }

	public Delivery {
		Objects.requireNonNull(kind);
		if (matchId.isBlank() || inningsId.isBlank() || strikerId.isBlank() || bowlerId.isBlank()) {
			throw new IllegalArgumentException("Match, innings, striker and bowler IDs are required");
		}
		if (seq <= 0) {
			throw new IllegalArgumentException("Sequence must be positive");
		}
		boolean supported = switch (kind) {
			case WICKET, WIDE -> batRuns == 0;
			case RUNS, NO_BALL -> (batRuns >= 0 && batRuns <= 4) || batRuns == 6;
		};
		if (!supported) {
			throw new IllegalArgumentException("Unsupported bat runs for " + kind + " (" + batRuns + ")");
		}
	}

	public boolean legal() {
		return kind == Kind.RUNS || kind == Kind.WICKET;
	}

	public int runs() {
		return batRuns + (legal() ? 0 : 1);
	}
}
