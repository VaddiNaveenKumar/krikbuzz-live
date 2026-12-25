package com.krikbuzz.live.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;

// Create snapshots with start, apply or replay. Each snapshot retains its innings history.
public record Score(Innings innings, int legalBalls, int wickets, int wides, int noBalls,
		boolean freeHit, Map<String, Integer> batterRuns, List<Over> completedOvers, Optional<Over> activeOver) {

	private static final int BALLS_PER_OVER = 6;

	public record Over(int number, List<Delivery> deliveries) {
		public Over {
			if (number < 1 || deliveries.isEmpty()) {
				throw new IllegalArgumentException("An over needs a positive number and at least one delivery");
			}
			deliveries = List.copyOf(deliveries);
		}

		public int runs() {
			return deliveries.stream().mapToInt(Delivery::runs).sum();
		}
	}

	public Score {
		Objects.requireNonNull(innings);
		Objects.requireNonNull(activeOver);
		if (legalBalls < 0 || legalBalls > (long) innings.oversLimit() * BALLS_PER_OVER
				|| wickets < 0 || wickets > Math.min(10, legalBalls) || wides < 0 || noBalls < 0
				|| (freeHit && noBalls == 0) || batterRuns.values().stream().anyMatch(runs -> runs < 0)) {
			throw new IllegalArgumentException("Impossible innings counters");
		}
		if (completedOvers.size() != legalBalls / BALLS_PER_OVER
				|| (activeOver.isEmpty() && legalBalls % BALLS_PER_OVER != 0)
				|| (activeOver.isPresent() && (activeOver.get().number() != completedOvers.size() + 1
						|| completedOvers.size() == innings.oversLimit()))) {
			throw new IllegalArgumentException("Overs disagree with legal balls");
		}
		batterRuns = Map.copyOf(batterRuns);
		completedOvers = List.copyOf(completedOvers);
	}

	public static Score start(Innings innings) {
		return new Score(innings, 0, 0, 0, 0, false, Map.of(), List.of(), Optional.empty());
	}

	public Score replay(Iterable<Delivery> deliveries) {
		Score score = this;
		for (Delivery delivery : deliveries) {
			score = score.apply(delivery);
		}
		return score;
	}

	public Score apply(Delivery delivery) {
		validate(delivery);
		var totals = new HashMap<>(batterRuns);
		totals.merge(delivery.strikerId(), delivery.batRuns(), Math::addExact);
		int nextLegal = delivery.legal() ? Math.incrementExact(legalBalls) : legalBalls;
		int nextWickets = wickets + (delivery.kind() == WICKET ? 1 : 0);
		int nextWides = wides + (delivery.kind() == WIDE ? 1 : 0);
		int nextNoBalls = noBalls + (delivery.kind() == NO_BALL ? 1 : 0);
		boolean nextFreeHit = delivery.kind() == NO_BALL || (freeHit && delivery.kind() == WIDE);

		// Membership uses the count before this ball. Only a legal ball can close the over.
		var events = new ArrayList<>(activeOver.map(Over::deliveries).orElse(List.of()));
		events.add(delivery);
		Over over = new Over(legalBalls / BALLS_PER_OVER + 1, events);
		List<Over> completed = completedOvers;
		Optional<Over> active = Optional.of(over);
		if (delivery.legal() && nextLegal % BALLS_PER_OVER == 0) {
			completed = new ArrayList<>(completedOvers);
			completed.add(over);
			active = Optional.empty();
		}
		return new Score(innings, nextLegal, nextWickets, nextWides, nextNoBalls,
				nextFreeHit, totals, completed, active);
	}

	private void validate(Delivery delivery) {
		if (ended()) {
			throw new IllegalStateException("Innings has ended");
		}
		if (!innings.matchId().equals(delivery.matchId()) || !innings.inningsId().equals(delivery.inningsId())) {
			throw new IllegalArgumentException("Delivery belongs to another match or innings");
		}
		if (delivery.seq() - 1 != seq()) {
			throw new IllegalArgumentException("Expected the next delivery after " + seq() + ", got " + delivery.seq());
		}
		if (freeHit && delivery.kind() == WICKET) {
			throw new IllegalArgumentException("Ordinary wicket on a free hit");
		}
	}

	public Optional<Over> latestOver() {
		if (activeOver.isPresent() || completedOvers.isEmpty()) {
			return activeOver;
		}
		return Optional.of(completedOvers.getLast());
	}

	public long seq() {
		return latestOver().map(over -> over.deliveries().getLast().seq()).orElse(innings.startingSeq());
	}

	public boolean startedOver() {
		return activeOver.isPresent() && activeOver.get().deliveries().size() == 1;
	}

	public boolean completedOver() {
		return activeOver.isEmpty() && !completedOvers.isEmpty();
	}

	public int extras() {
		return wides + noBalls;
	}

	public int runs() {
		return batterRuns.values().stream().mapToInt(Integer::intValue).sum() + extras();
	}

	public String overs() {
		return overs(legalBalls);
	}

	public static String overs(int legalBalls) {
		return legalBalls / BALLS_PER_OVER + "." + legalBalls % BALLS_PER_OVER;
	}

	public String runRate() {
		return runRate(runs(), legalBalls);
	}

	public static String runRate(int runs, int legalBalls) {
		if (legalBalls == 0) {
			return "0.00";
		}
		return BigDecimal.valueOf((long) runs * BALLS_PER_OVER)
				.divide(BigDecimal.valueOf(legalBalls), 2, RoundingMode.HALF_UP).toPlainString();
	}

	public boolean targetReached() {
		return innings.target().isPresent() && runs() >= innings.target().getAsInt();
	}

	public boolean ended() {
		return wickets == 10 || completedOvers.size() == innings.oversLimit() || targetReached();
	}
}
