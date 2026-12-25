package com.krikbuzz.live.persistence;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "krikbuzz.demo.enabled", havingValue = "true")
class DemoClock {
	private final DemoSimulator simulator;

	DemoClock(DemoSimulator simulator) {
		this.simulator = simulator;
	}

	@PostConstruct
	void resume() {
		simulator.initialize();
	}

	// Spring logs a failed scheduled invocation and continues on the next fixed-rate tick.
	@Scheduled(fixedRate = 2000)
	void tick() {
		simulator.tick(DemoSimulator.Outcome.draw());
	}
}
