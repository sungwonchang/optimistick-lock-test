# lab-refstyle R1~R8 검증 보고 (task_8077530e8aff)

- 작성: 2026-12-04, 마지막 전체 실행 `local/lane.sh refstyle :lab-refstyle:test` → BUILD SUCCESSFUL, 46 tests, 실패 0
- 환경(증거 파일 ENV 줄): Spring Boot 4.2.0 · Spring Framework 7.1.0 · Spring Data JPA 4.2.0 · Hibernate ORM 7.4.15.Final · JDK 25.0.4 · PostgreSQL 17.6 · pgjdbc 42.7.14 · READ COMMITTED
- 이 파일은 보고용으로 따로 만든 것이다(테스트가 만들지 않는다). 필요 없으면 지워도 된다.

## 결론

**"`@Version` 이 없으면 낙관적 락 예외가 나지 않는다"는 주장은 틀렸다(반증).** 다만 예외가 나는 조건은 "동시 수정"이 아니다.

- 행이 그대로 있는 상태에서 양쪽이 같은 행을 고치면(층 서비스 `update`) **예외는 0 건이고 조용히 lost update** 가 난다. UPDATE 의 WHERE 절이 `where order_no=?` 뿐이라 감지할 장치가 없다.
- 낙관적 락 예외(`ObjectOptimisticLockingFailureException`)는 **고치려던 행이 그사이 지워져 UPDATE · DELETE 가 0 건 처리됐을 때** 난다. Hibernate 가 `@Version` 과 상관없이 처리 건수가 1 이 아니면 던진다. 생성형 키 엔티티를 지워진 id 로 merge 할 때도 난다(R6-a).
- 도메인 서비스(`getForUpdate` NOWAIT)끼리 부딪히면 기다리지 않고 바로 `CannotAcquireLockException`(55P03)이 난다. 낙관적 락 예외가 아니다.

## 1. 시나리오별 결과

약어
- OOLFE = `org.springframework.orm.ObjectOptimisticLockingFailureException`, SOSE = `org.hibernate.StaleObjectStateException`, SSE = `org.hibernate.StaleStateException`
- **0 건 체인** = `OOLFE ← SOSE ← SSE`, SQLState 없음. 메시지(세 예외 모두 같은 본문)
  - 배치 1000: `Batch update returned unexpected row count from update 0 (expected row count 1 but was 0) [<SQL>] for entity [<엔티티 FQCN> with id '<키>']`
  - 배치 끔: `Unexpected row count (expected row count 1 but was 0) [<SQL>] for entity [<엔티티 FQCN> with id '<키>']`
- **NOWAIT 체인** = `CannotAcquireLockException ← org.hibernate.exception.LockTimeoutException ← PSQLException`, SQLState 55P03, `could not obtain lock on row in relation "sample_order"`, SQL `… where soe1_0.order_no=? for no key update of soe1_0 nowait`
- 증거 경로는 `evidence/lab-refstyle/<클래스>/<메서드>.log`. R3 · R4 · R5 는 `…Batch1000Test` 와 `…BatchOffTest` 두 클래스에 같은 메서드가 있다.

| 시나리오 | 테스트 `클래스#메서드` | 관측 결과 | 예상과 |
|---|---|---|---|
| R1-a | `R1LayerServiceUpdateRaceTest#a_modelRoundTrip_overwritesEarlierCommitWithoutException` | 예외 없음. 최종 status=PREPARING, receiver_name=seed-receiver(consumer 변경 사라짐), updated_by=batch. batch UPDATE = `update lab_ref.sample_order set delivery_memo=?,member_no=?,ordered_at=?,receiver_name=?,status_code=?,total_pay_amount=?,updated_at=?,updated_by=? where order_no=?` | 일치 |
| R1-b | `R1LayerServiceUpdateRaceTest#b_overlappingUpdates_secondWaitsThenSucceeds` | batch 커밋의 UPDATE 가 consumer 의 행 잠금을 기다림(pg_blocking_pids 확인) → consumer 커밋 뒤 예외 없이 완료. 최종 PREPARING / seed-receiver(consumer 변경 사라짐) / updated_by=batch | 일치 |
| R1-c | `R1LayerServiceUpdateRaceTest#c_sameColumn_lastCommitWins` | 대기 후 예외 없음. receiver_name=batch-receiver, updated_by=batch | 일치 |
| R1-d | `R1LayerServiceUpdateRaceTest#d_repeatedConcurrentUpdates_neverThrow` | 200 회 × 3 번 실행 모두 **예외 0 건**, **두 변경이 다 남은 회차 0** (매 회 한쪽이 사라짐). 사라진 쪽: consumer 120/96/65 회, batch 80/104/135 회(실행마다 다름) | 예외 0 일치. 소실 빈도는 아래 3 절 |
| R2-a | `R2DomainServiceLockedUpdateTest#a_domainServiceNowait_failsFastThenSucceedsWithoutLostUpdate` | consumer 커밋 전 batch `markAsShipped` 가 약 5 ms 만에 실패: NOWAIT 체인(`PessimisticLockingFailureException` 하위). consumer 커밋 뒤 재호출 성공, 최종 SHIPPED / consumer-receiver / batch (lost update 없음) | 일치 (LockTimeoutException 은 Hibernate 패키지의 것) |
| R2-b | `R2DomainServiceLockedUpdateTest#b_layerServiceBypassesLock_waitsThenOverwrites` | batch 의 층 서비스 조회는 잠금 없이 바로 통과(FOR 절 없는 SELECT), 서비스 커밋의 UPDATE 가 consumer 의 FOR NO KEY UPDATE 잠금을 기다림(확인) → consumer 커밋 뒤 예외 없이 성공. 최종 PREPARING / **seed-receiver(consumer 변경 사라짐)** / batch | 기록 |
| R3-a | `R3OrderUpdateDeleteRace…#a_pendingUpdate_thenDeleteCommitted_updateCountZero` | batch 커밋에서 0 건 체인(`update lab_ref.sample_order set … where order_no=?`, id 'R3A-0001') | 일치 (SOSE · SSE 가 모두 체인에 있음) |
| R3-b | `R3OrderUpdateDeleteRace…#b_updateWaitsOnUncommittedDelete_thenUpdateCountZero` | batch UPDATE 가 consumer 의 DELETE 잠금을 기다림(확인) → consumer 커밋 뒤 0 건 체인(UPDATE) | 기록 (R3-a 와 같은 예외) |
| R3-c | `R3OrderUpdateDeleteRace…#c_updateAfterDeleteCommitted_failsOnRead` | `ObjectRetrievalFailureException` 단독(cause 없음), `Object of class [lab.optlock.refstyle.order.sampleorder.entity.SampleOrderEntity] with identifier [R3C-0001]: not found`. UPDATE 안 나감 | 일치 |
| R3-d(i) | `R3OrderUpdateDeleteRace…#d1_sequentialDeletes_secondIsNoop` | 예외 없음. 뒤쪽은 SELECT 1 건만, DELETE 없음 | 일치 |
| R3-d(ii) | `R3OrderUpdateDeleteRace…#d2_overlappingDeletes_secondCommitFails` | 뒤쪽 커밋에서 0 건 체인(`delete from lab_ref.sample_order where order_no=?`). 배치 1000 은 실패 직후 batch 스레드가 그 키로 SELECT 를 1 건 더 보냄 | 기록 |
| R4-a | `R4OrderLineRace…#a_pendingLineUpdate_thenLinesDeleted_updateCountZero` | batch 커밋에서 0 건 체인(`update lab_ref.sample_order_line set item_name=?,item_no=?,quantity=?,sale_amount=?,updated_at=?,updated_by=? where line_no=? and order_no=?`, id 'SampleOrderLineEntityId(orderNo=R4A-0001, lineNo=1)') | 일치 |
| R4-b | `R4OrderLineRace…#b_overlappingDeleteAll_secondCommitFails` | 뒤쪽 커밋에서 0 건 체인(첫 상품 DELETE). 배치 1000: DELETE 2 건을 한 배치로 보낸 뒤 실패 + SELECT 1 건 추가. 배치 끔: 첫 DELETE 직후 실패(둘째 DELETE 안 나감) | 기록 |
| R4-c(1) | `R4OrderLineRace…#c1_lineUpdateWaitsOnDomainDelete_thenUpdateCountZero` | consumer `domainService.delete` flush 후 커밋 전, batch `lineService.update`(서비스 트랜잭션)의 UPDATE 가 대기(확인) → consumer 커밋 뒤 0 건 체인 | 기록 |
| R4-c(2) | `R4OrderLineRace…#c2_changeReceiverFailsFastOnDomainDelete` | 같은 상황에서 batch `changeReceiver` 는 즉시 NOWAIT 체인(55P03). consumer 커밋 뒤 재호출은 `ObjectRetrievalFailureException` | 기록 |
| R4-c(3) | `R4OrderLineRace…#c3_domainDeleteWaitsOnChangeReceiverLock_thenDeletes` | batch 가 `changeReceiver` 로 주문을 잠근 동안 consumer 의 `domainService.delete` 는 주문 DELETE 에서 대기(확인) → batch 커밋 뒤 예외 없이 삭제 완료(batch 의 변경은 삭제로 사라짐) | 기록 |
| R4-d(1) | `R4OrderLineRace…#d1_replaceLinesWithNewLineNos_staleUpdateFails` | batch 커밋에서 0 건 체인(순번 1 UPDATE). 남은 순번 [3, 4] | 기록 |
| R4-d(2) | `R4OrderLineRace…#d2_replaceLinesWithSameLineNos_staleUpdateOverwrites` | 예외 없음. batch 가 새 상품 1 을 덮어씀: quantity=9, **item_no=ITEM-1 · item_name=item 1(consumer 가 넣은 NEW-ITEM-1 을 옛 값으로 되돌림)**, created_by=consumer, updated_by=batch. consumer 쪽은 같은 키 merge 때 Hibernate 가 대기 중인 DELETE 를 먼저 flush 해 유니크 위반 없이 교체됨 | 일치 + 추가 발견 |
| R5-a | `R5CreateMergeRace…#a_createWithExistingKey_overwritesViaMerge` | 예외 없음. consumer SQL = SELECT → `update … where order_no=?`(INSERT 없음). `update` 로는 안 바뀌는 member_no · ordered_at 까지 덮어쓰고 모델에 없던 delivery_memo 는 null, created_by 는 유지 | 일치 |
| R5-b | `R5CreateMergeRace…#b1_concurrentCreateSameNewKey_uniqueViolationAtFlush` | batch INSERT 가 consumer 커밋을 기다림(확인) 뒤 23505. `TxActor.startFlush`(EntityManager.flush 직접) 경로라 스프링 변환 없음: `org.hibernate.exception.ConstraintViolationException ← java.sql.BatchUpdateException ← PSQLException`(배치 끔은 BatchUpdateException 없음), `duplicate key value violates unique constraint "sample_order_pkey"` | 기록 (도구 특성, 3 절) |
| R5-b | `R5CreateMergeRace…#b2_concurrentCreateSameNewKey_uniqueViolationAtCommit` | 커밋 경로(앱이 보는 모양): `DataIntegrityViolationException ← ConstraintViolationException ← BatchUpdateException ← PSQLException`(배치 끔은 BatchUpdateException 없음), SQLState 23505. 낙관적 락 예외 아님 | 일치 (DuplicateKeyException 아님) |
| R5-c | `R5CreateMergeRace…#c_mergeUpdateRacesWithDelete_updateCountZero` | batch 커밋에서 0 건 체인(UPDATE). merge 는 INSERT 가 아니라 UPDATE 를 예약했었다 | 일치 |
| R6-a | `R6GeneratedKeyMergeTest#a_createWithDeletedGeneratedId_throwsOptimisticLockFailure` | `OOLFE ← SOSE` (SSE 없음, SQLState 없음), `Row was already updated or deleted by another transaction for entity [lab.optlock.refstyle.memo.entity.SampleMemoEntity with id '<id>']`. SQL 을 보내기 전 merge 단계에서 남. INSERT · UPDATE 없음 | 일치 |
| R6-b | `R6GeneratedKeyMergeTest#b_memoUpdateRacesWithDelete_updateCountZero` | batch 커밋에서 0 건 체인(`update lab_ref.sample_memo set …`) | 기록 |
| R6-c | `R6GeneratedKeyMergeTest#c_assignedKeyOrder_createAfterDelete_insertsAgain` | 예외 없음. SELECT → INSERT 로 다시 생김(created_by=batch) | 일치 |
| R7 | `R7RepeatableReadTest#repeatableRead_concurrentUpdate_serializationFailure` | `CannotAcquireLockException ← org.hibernate.exception.LockAcquisitionException ← java.sql.BatchUpdateException ← PSQLException`, SQLState 40001, `could not serialize access due to concurrent update`. `OptimisticLockingFailureException` 하위가 아님. 최종 consumer-receiver / PAID / updated_by=consumer | 일치 |
| R8 | `R8RetryAfterStaleTest#orderUpdate_retryAfterRowCountZero_failsOnRead` | 1 차 0 건 체인 → 새 트랜잭션 재시도는 `ObjectRetrievalFailureException` 단독(조회 실패) | 일치 |
| R8 | `R8RetryAfterStaleTest#lineUpdate_retryAfterRowCountZero_failsOnRead` | 1 차 0 건 체인 → 재시도는 `ObjectRetrievalFailureException` (`…SampleOrderLineEntity] with identifier [SampleOrderLineEntityId(orderNo=R8L-0001, lineNo=1)]: not found`) | 일치 |

## 2. "행 하나를 양쪽에서 거의 동시에 수정하면 어떤 오류가 나는가" — 경로별

- **층 서비스 `update` 끼리 (잠금 없음)**: 행이 있는 한 오류가 나지 않는다. 겹치면 뒤쪽 UPDATE 가 앞쪽 커밋까지 기다린 뒤 성공한다(READ COMMITTED 재평가). `update` 가 수정 가능한 컬럼을 전부 모델 값으로 덮어쓰므로 다른 컬럼을 고친 경우에도 한쪽 변경이 사라진다(R1-a · b · d). R1-d 에서는 200 회 모두 사라졌다.
- **도메인 서비스끼리 (`getForUpdate` NOWAIT)**: 상대가 행을 잠근 동안(잠가 읽은 뒤, 또는 UPDATE · DELETE 를 보낸 뒤 커밋 전) 부른 쪽이 기다리지 않고 즉시 `CannotAcquireLockException`(55P03)으로 실패한다. 잠금이 풀린 뒤 다시 부르면 최신 행으로 성공하고 lost update 가 없다(R2-a). 낙관적 락 예외는 나지 않는다.
- **도메인 서비스 + 층 서비스 혼용**: 층 서비스는 잠금을 건너뛰므로 조회는 통과하고 UPDATE 만 기다렸다가 예외 없이 덮어쓴다(R2-b, lost update). 도메인 서비스의 잠금은 모든 쓰기 경로가 도메인 서비스를 거칠 때만 의미가 있다.
- **삭제가 끼는 경우**: 이 경로에서만 낙관적 락 예외가 난다. 고치거나 지우려던 행이 그사이 지워져 UPDATE · DELETE 가 0 건이면 커밋(바깥 트랜잭션이 없으면 서비스 호출 반환) 때 0 건 체인 `OOLFE ← SOSE ← SSE` 가 난다(R3-a · b · d(ii), R4-a · b · c(1) · d(1), R5-c, R6-b). 삭제가 이미 커밋된 뒤 호출을 시작하면 조회에서 `ObjectRetrievalFailureException` 이 난다(R3-c, R4-c(2), R8). 차례로 지우면 뒤쪽은 아무 일도 하지 않는다(R3-d(i)). 같은 키로 다시 넣으면 낙관적 락 예외 없이 새 행을 덮어쓴다(R4-d(2)). 반대로 상대가 잠근 행을 지우려는 쪽은 기다렸다가 성공한다(R4-c(3)).
- **create(merge)**: 있는 키는 SELECT 후 UPDATE 로 덮어쓴다(R5-a). 같은 새 키 동시 생성은 23505 `DataIntegrityViolationException`(R5-b). 생성형 키 + 지워진 id 의 detached merge 는 SQL 전에 `OOLFE ← SOSE`(R6-a).
- **격리수준 REPEATABLE READ**: 스냅샷 이후 고쳐진 행을 UPDATE 하면 PostgreSQL 이 40001 로 막고 스프링은 `CannotAcquireLockException`(비관적 락 계열)으로 바꾼다. lost update 는 막히지만 낙관적 락 예외로 잡히지 않는다(R7).

## 3. 예상과 달랐던 것

1. **0 건 체인의 모양 (R3-a 등)**: 예상 "SOSE(또는 SSE)" → 실제로는 둘 다 체인에 있다(`OOLFE ← SOSE ← SSE`). 메시지에 `Row was updated or deleted by another transaction` 문구가 없고 `… unexpected row count … (expected row count 1 but was 0) [SQL] for entity [… with id '…']` 형식이다(Hibernate 7.4 의 메시지).
2. **R6-a 메시지**: `Row was already updated or deleted by another transaction for entity [… with id '…']` 이고 SSE 가 체인에 없다. merge 단계(SQL 전)에서 던지기 때문으로 보인다.
3. **R5-b**: 스프링 변환 결과는 `DuplicateKeyException` 이 아니라 `DataIntegrityViolationException` 그 자체다. 또 지시대로 `startFlush` 로 확인한 경로는 `TxActor.flush` 가 `EntityManager.flush` 를 직접 불러 스프링 변환을 거치지 않으므로 최상위가 `org.hibernate.exception.ConstraintViolationException` 이다. 앱이 보는 모양을 남기려고 커밋 변형(b2)을 따로 두었다.
4. **R1-d 소실 빈도**: "가끔"이 아니라 3 번 실행 모두 200 회 전부에서 한쪽 변경이 사라졌다. 출발선 직후 두 `get` 이 모두 상대 `update` 의 커밋 전에 끝나기 때문이다(모델 왕복의 창이 `update` 트랜잭션보다 앞에 있어 넓다).
5. **R4-d(2)**: 덮어쓰기는 예상대로지만, batch 가 고치지 않은(setter 가 없는) item_no · item_name 까지 옛 값으로 되돌린다. 동적 UPDATE 가 아니어서 로딩 당시 값으로 모든 컬럼을 보내기 때문이다.
6. **배치 1000 에서 0 건 DELETE 직후의 추가 SELECT (R3-d(ii), R4-b)**: `Aborting JDBC batch` 직후 그 키로 SELECT 가 한 번 더 나간다. 0 건 UPDATE 와 배치 끔에서는 없다. 원인은 확인 필요(Hibernate 7.4 의 배치 실패 처리로 추정).
7. **R2-a 체인의 LockTimeoutException**: `jakarta.persistence.LockTimeoutException` 이 아니라 `org.hibernate.exception.LockTimeoutException` 이고, 그 사이에 다른 예외가 없다(이름은 예상과 같다).

## 4. 배치 크기(1000 / 끔)에 따라 달라진 것

- 0 건 처리 경로의 예외 클래스 체인과 실패 시점 · 최종 값은 같다. **메시지 앞부분만 다르다**(`Batch update returned unexpected row count from update 0 …` / `Unexpected row count …`).
- R4-b: 배치 1000 은 DELETE 2 건을 모두 보낸 뒤 결과 검사에서 실패하고, 배치 끔은 첫 DELETE 직후 실패해 둘째를 보내지 않는다.
- 배치 1000 에서만 0 건 DELETE 실패 직후 SELECT 1 건이 더 나간다(3 절 6).
- R5-b 유니크 위반: 배치 1000 은 체인에 `java.sql.BatchUpdateException` 이 끼고 메시지가 `could not execute batch [Batch entry 0 insert …]`, 배치 끔은 BatchUpdateException 없이 `could not execute statement […]`. SQLState 23505 는 같다.
- R6 · R7 · R8 은 배치 1000 으로만 돌렸다(R7 체인의 BatchUpdateException 은 배치 1000 이라서 끼는 것이다).

## 5. src/main 추가 · 건너뛴 것 · 도구 불편

- **src/main 추가: 없음.** 기존 서비스 메서드만 썼다.
- **만든 파일(테스트만)**: `lab-refstyle/src/test/java/lab/optlock/refstyle/` 의 `RefstyleRaceTestSupport`(공용 준비 · 확인 · 단언), `R1LayerServiceUpdateRaceTest`, `R2DomainServiceLockedUpdateTest`, `R3OrderUpdateDeleteRaceScenarios` + `…Batch1000Test` · `…BatchOffTest`, `R4OrderLineRaceScenarios` + 둘, `R5CreateMergeRaceScenarios` + 둘, `R6GeneratedKeyMergeTest`, `R7RepeatableReadTest`, `R8RetryAfterStaleTest`. 리포지토리는 준비 · 정리 · 결과 확인에만 썼다.
- **건너뛴 시나리오: 없음.** 범위를 넓힌 것: R4-c 를 세 갈래(1)(2)(3)로, R5-b 를 flush · 커밋 두 갈래로, R5 를 배치 1000 · 끔 두 하위 클래스로 돌렸다. R2-a 는 `markAsShipped` 만 썼다(`cancel` 은 같은 `transit` 흐름).
- **도구(lab-support) 불편** — 직접 고치지 않았다.
  1. pgjdbc 가 lab-refstyle 의 테스트 컴파일 클래스패스에 없다(`runtimeOnly` · `testFixturesImplementation`). `PSQLException.class` 를 쓸 수 없어 `Class.forName` 으로 읽었다(`RefstyleRaceTestSupport.PSQL_EXCEPTION`). testFixtures 에서 pgjdbc 를 api 로 노출하면 풀린다.
  2. `TxActor.flush()` · `startFlush()` 는 스프링 예외 변환을 거치지 않는다. 앱이 보는 예외(커밋 시점)와 다를 수 있다는 점이 Javadoc 에 없다(R5-b 참고).
  3. R1-d 증거 로그가 10,222 줄이다. 반복 시나리오에서 SQL 기록을 잠시 끄는 수단이 없다.
  4. `awaitBlockedBy` 는 기다리는 쪽이 `begin()` 없이 서비스 트랜잭션이면 "blocker 때문에 기다리는 아무 백엔드"로 판단한다. 같은 DB 의 다른 작업자 백엔드와 구분하지 못하지만 스키마가 달라 이번 실행에는 영향이 없었다.

## 6. 마지막 전체 실행

- 명령: `local/lane.sh refstyle :lab-refstyle:test` (2026-12-04 12:23 경)
- 결과: BUILD SUCCESSFUL, **46 tests**(새로 만든 44 + 기존 `RefstyleSmokeTest` 2), failures 0, errors 0, skipped 0
- `evidence/lab-refstyle/SUMMARY.md`: 46 행 모두 PASSED
