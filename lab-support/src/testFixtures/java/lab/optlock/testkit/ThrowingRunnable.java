package lab.optlock.testkit;

/** 체크 예외를 던질 수 있는 {@link Runnable}. */
@FunctionalInterface
public interface ThrowingRunnable {

    void run() throws Exception;
}
