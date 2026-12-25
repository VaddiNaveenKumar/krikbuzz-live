package com.krikbuzz.live.persistence;

import java.util.List;

import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Score;

/** Public snapshots shared by HTTP and the socket stream. */
public final class Feed {
	private Feed() {}

	public record Team(String id, String name) {}

	// Even ordinals chase. The same roster opens each game.
	record Round(long game, int innings, Team battingTeam, Team bowlingTeam) {
		private static final Team KITES = new Team("kites", "Kochi Kites");
		private static final Team WAVES = new Team("waves", "Vizag Waves");

		static Round of(long ordinal) {
			long game = (ordinal - 1) / 2 + 1;
			return ordinal % 2 == 1 ? new Round(game, 1, KITES, WAVES) : new Round(game, 2, WAVES, KITES);
		}

		String result(boolean ended, Integer target, int runs) {
			if (!ended || target == null) {
				return null;
			}
			if (runs == target - 1) {
				return "tie";
			}
			return runs >= target ? battingTeam.id() : bowlingTeam.id();
		}
	}

	public record Totals(int runs, int wickets, int legalBalls, String overs, String runRate) {
		static Totals of(int runs, int wickets, int legal) {
			return new Totals(runs, wickets, legal, Score.overs(legal), Score.runRate(runs, legal));
		}
	}

	public record Ball(String type, String matchId, long seq, String inningsId, long game, int innings,
			Team battingTeam, Team bowlingTeam, Integer target, int over, boolean startedOver,
			boolean completedOver, String strikerId, String bowlerId, Delivery.Kind outcome, int batRuns,
			int extras, Long recordedAtMs, Totals score, boolean inningsEnded, String result) {}

	public record Match(String id, long lastSeq, String inningsId, long game, int innings,
			Team battingTeam, Team bowlingTeam, Integer target, int oversLimit, Totals score,
			int over, boolean completedOver, List<Ball> currentOver, boolean inningsEnded, String result) {}
}
