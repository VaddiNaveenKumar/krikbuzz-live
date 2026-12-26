package com.krikbuzz.live.persistence;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PredictionSettlementTest {
	@ParameterizedTest
	@CsvSource({"0,10,3,0", "5,10,3,0", "6,3,10,3", "10,3,10,3", "11,0,3,10", "40,0,3,10"})
	void scoringMatrix(int runs, int low, int middle, int high) {
		assertEquals(low, PredictionSettlement.points(runs, "0-5"));
		assertEquals(middle, PredictionSettlement.points(runs, "6-10"));
		assertEquals(high, PredictionSettlement.points(runs, "11+"));
	}
}
