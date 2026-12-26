package com.krikbuzz.live.persistence;

import java.util.List;
import java.util.OptionalInt;

import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Innings;
import com.krikbuzz.live.scoring.Score;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class MatchService {

	private final MatchRepository repository;
	private final PredictionSettlement settlement;

	MatchService(MatchRepository repository, PredictionSettlement settlement) {
		this.repository = repository;
		this.settlement = settlement;
	}

	public Score create(String matchId, String inningsId, int oversLimit, OptionalInt target) {
		Innings first = new Innings(matchId, inningsId, 0, oversLimit, target);
		repository.createMatch(first);
		repository.insertInnings(first, target.isPresent() ? 2 : 1);
		return Score.start(first);
	}

	public Score openNext(String matchId, String expectedInningsId, String nextId, int oversLimit, OptionalInt target) {
		var cursor = lockCurrent(matchId, expectedInningsId);
		if (!rebuild(matchId, cursor).ended()) {
			throw new IllegalStateException("Current innings is still open");
		}
		Innings next = new Innings(matchId, nextId, cursor.lastSeq(), oversLimit, target);
		repository.insertInnings(next, Math.incrementExact(repository.ordinal(matchId, expectedInningsId)));
		repository.switchInnings(next);
		return Score.start(next);
	}

	public Score append(String matchId, String inningsId, String strikerId, String bowlerId,
			Delivery.Kind kind, int batRuns) {
		var cursor = lockCurrent(matchId, inningsId);
		Score before = rebuild(matchId, cursor);
		long seq = Math.incrementExact(cursor.lastSeq());
		Delivery ball = new Delivery(matchId, inningsId, seq, strikerId, bowlerId, kind, batRuns);
		Score after = before.apply(ball);
		repository.insertDelivery(ball, after);
		if (after.completedOver() || after.ended()) {
			settlement.resolve(after, repository.ordinal(matchId, inningsId));
		}
		repository.advance(matchId, seq);
		return after;
	}

	private MatchRepository.Cursor lockCurrent(String matchId, String inningsId) {
		var cursor = repository.cursor(matchId, true);
		if (!cursor.inningsId().equals(inningsId)) {
			throw new IllegalArgumentException("Expected the current innings for match " + matchId);
		}
		return cursor;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Score recover(String matchId) {
		return rebuild(matchId, repository.cursor(matchId, false));
	}

	Score rebuild(String matchId, MatchRepository.Cursor cursor) {
		Innings innings = repository.innings(matchId, cursor.inningsId());
		var events = repository.inningsDeliveries(matchId, cursor.inningsId());
		Score score = Score.start(innings).replay(events);
		if (score.seq() != cursor.lastSeq()) {
			throw new IllegalStateException("Innings history disagrees with match cursor for " + matchId);
		}
		return score;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public List<Delivery> since(String matchId, long since) {
		if (since < 0) {
			throw new IllegalArgumentException("Cursor must be nonnegative");
		}
		long last = repository.cursor(matchId, false).lastSeq();
		List<Delivery> events = repository.since(matchId, since);
		long expected = since;
		for (Delivery ball : events) {
			if (ball.seq() != Math.incrementExact(expected)) {
				throw new IllegalStateException("Gap in delivery history for " + matchId);
			}
			expected = ball.seq();
		}
		if (expected != Math.max(since, last)) {
			throw new IllegalStateException("Delivery history disagrees with match cursor for " + matchId);
		}
		return List.copyOf(events);
	}
}
