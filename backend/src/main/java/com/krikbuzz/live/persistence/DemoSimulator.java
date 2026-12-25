package com.krikbuzz.live.persistence;

import java.util.ArrayList;
import java.util.NoSuchElementException;
import java.util.OptionalInt;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Score;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;

@Service
@Transactional
public class DemoSimulator {
	private static final String ID = "demo";
	private static final int OVERS = 5;
	private final MatchRepository repository;
	private final MatchService matches;

	DemoSimulator(MatchRepository repository, MatchService matches) {
		this.repository = repository;
		this.matches = matches;
	}

	public Score initialize() {
		MatchRepository.Cursor cursor;
		try {
			cursor = repository.cursor(ID, true);
		} catch (NoSuchElementException absent) {
			return matches.create(ID, "game-1-1", OVERS, OptionalInt.empty());
		}
		return matches.rebuild(ID, cursor);
	}

	public record Outcome(Delivery.Kind kind, int runs) {
		static Outcome draw() {
			var random = ThreadLocalRandom.current();
			return switch (random.nextInt(16)) {
				case 0 -> new Outcome(WICKET, 0);
				case 1 -> new Outcome(WIDE, 0);
				case 2 -> new Outcome(NO_BALL, random.nextInt(3));
				default -> new Outcome(RUNS, switch (random.nextInt(10)) {
					case 0, 1, 2 -> 0;
					case 3, 4, 5 -> 1;
					case 6 -> 2;
					case 7 -> 3;
					case 8 -> 4;
					default -> 6;
				});
			};
		}
	}

	public Score tick() {
		return advance(Outcome::draw);
	}

	public Score tick(Outcome draw) {
		return advance(() -> draw);
	}

	private Score advance(Supplier<Outcome> draw) {
		var cursor = repository.cursor(ID, true);
		var score = matches.rebuild(ID, cursor);
		long ordinal = repository.ordinal(ID, cursor.inningsId());
		if (score.ended()) {
			ordinal = Math.incrementExact(ordinal);
			var next = Feed.Round.of(ordinal);
			var target = next.innings() == 2 ? OptionalInt.of(Math.incrementExact(score.runs())) : OptionalInt.empty();
			score = matches.openNext(ID, cursor.inningsId(), "game-" + next.game() + "-" + next.innings(), OVERS, target);
		}
		var play = nextPlay(score, Feed.Round.of(ordinal), draw.get());
		return matches.append(ID, score.innings().inningsId(), play.striker(), play.bowler(),
				play.outcome().kind(), play.outcome().runs());
	}

	record Play(String striker, String bowler, Outcome outcome) {}

	// Reconstruct only the batting order. Score owns every counter and free-hit rule.
	static Play nextPlay(Score score, Feed.Round round, Outcome draw) {
		int striker = 1;
		int partner = 2;
		int next = 3;
		int extras = 0;
		var overs = new ArrayList<>(score.completedOvers());
		score.activeOver().ifPresent(overs::add);
		for (var over : overs) {
			for (var ball : over.deliveries()) {
				extras = ball.legal() ? 0 : extras + 1;
				if (ball.kind() == WICKET) {
					striker = next++;
				} else if (ball.batRuns() % 2 == 1) {
					int swap = striker;
					striker = partner;
					partner = swap;
				}
			}
			if (over.number() <= score.completedOvers().size()) {
				int swap = striker;
				striker = partner;
				partner = swap;
			}
		}
		if ((score.freeHit() && draw.kind() == WICKET)
				|| (extras >= 2 && (draw.kind() == WIDE || draw.kind() == NO_BALL))) {
			draw = new Outcome(RUNS, 0);
		}
		int bowler = 7 + score.completedOvers().size() % 5;
		return new Play(round.battingTeam().id() + "-" + striker, round.bowlingTeam().id() + "-" + bowler, draw);
	}
}
