# lab-support — 테스트 실행 요약

이번 실행에서 돈 테스트만 담긴다. 예외 열은 테스트가 `Evidence.capture` 로 기록한 예외의 cause 체인이다.

| 테스트 | 무엇을 확인하나 | 결과 | 기록된 예외 (바깥 <- 안쪽) |
|---|---|---|---|
| [`TestKitSelfTest.captureReturnsTheThrownException`](TestKitSelfTest/captureReturnsTheThrownException.log) | Evidence.capture 는 던져진 예외를 돌려주고 체인을 증거에 남긴다 | PASSED | 없는 행 get => ObjectRetrievalFailureException |
| [`TestKitSelfTest.getForUpdateFailsFastOnLockedRow`](TestKitSelfTest/getForUpdateFailsFastOnLockedRow.log) | getForUpdate 는 다른 트랜잭션이 잠근 행에서 기다리지 않고 실패한다 (NOWAIT, SQLState 55P03) | PASSED | tx2 getForUpdate => CannotAcquireLockException <- LockTimeoutException <- PSQLException |
| [`TestKitSelfTest.secondUpdateWaitsForTheFirstTransaction`](TestKitSelfTest/secondUpdateWaitsForTheFirstTransaction.log) | tx1 이 수정하고 커밋하지 않은 행을 tx2 가 수정하면 tx1 의 커밋까지 기다린다 — 대기를 DB 에서 확인한다 | PASSED | (예외 없음) |
