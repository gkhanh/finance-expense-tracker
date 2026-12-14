package com.financetracker.identity.outbox;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import org.junit.jupiter.api.Test;

class OutboxRelayTest {

    private final OutboxPublisher publisher = mock(OutboxPublisher.class);
    private final OutboxRelay relay = new OutboxRelay(publisher, Clock.systemUTC());

    @Test
    void keepsPublishingWhileBatchesAreFull() {
        when(publisher.publishBatch(anyInt())).thenReturn(100, 100, 7);

        relay.relay();

        verify(publisher, times(3)).publishBatch(100);
    }

    @Test
    void aFailedRunDoesNotKillTheScheduler() {
        when(publisher.publishBatch(anyInt())).thenThrow(new IllegalStateException("Kafka down"));

        assertThatCode(relay::relay).doesNotThrowAnyException();
    }
}
