package lab.optlock.testkit;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

/**
 * Hibernate 의 SQL · 바인딩 · 배치 로그를 {@link EvidenceRecorder} 로 넘기는 Logback appender.
 * {@code logback-test.xml} 이 해당 로거에 붙인다.
 */
public final class EvidenceAppender extends AppenderBase<ILoggingEvent> {

    @Override
    protected void append(ILoggingEvent event) {
        EvidenceRecorder.onLog(event.getThreadName(), event.getLoggerName(), event.getFormattedMessage());
    }
}
