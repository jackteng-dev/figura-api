package dev.jackteng.figura.service;

import java.time.Clock;
import java.time.Instant;

/** Single-process failure counter. Failure messages never contain model input or output. */
public final class AiCircuitBreaker {
    private final Clock clock;
    private int failures;
    private Instant until=Instant.MIN;
    public AiCircuitBreaker(){this(Clock.systemUTC());}
    public AiCircuitBreaker(Clock clock){this.clock=clock;}
    public synchronized boolean open(){return clock.instant().isBefore(until);}
    public synchronized void check(){if(open())throw new IllegalStateException("AI unavailable");}
    public synchronized void success(){if(!open()){failures=0;until=Instant.MIN;}}
    public synchronized void failure(){if(!open()&&++failures>=3){until=clock.instant().plusSeconds(60);failures=0;}}
}
