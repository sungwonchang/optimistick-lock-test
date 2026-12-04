# `@Version` 없는 JPA 엔티티에서 낙관적 락 예외가 나는가

"버전 필드가 없으면 낙관적 락 예외가 나지 않는다"는 주장을 실행 가능한 테스트로 판정한 저장소다.
Spring Boot 4.2.0 · Hibernate ORM 7.4.15 · PostgreSQL 17.6 · JDK 25 에서 테스트 103 건(`lab-classic` 46 · `lab-refstyle` 54 · `lab-support` 3)이 모두 통과한다.
Docker 만으로 재현할 수 있고([실행 방법](#실행-방법)), `evidence/` 의 증거는 2026-12-04 에 Docker 에서 돌린 결과다.

## 결론

**주장은 틀렸다. `@Version` 이 없어도 낙관적 락 예외(`ObjectOptimisticLockingFailureException`)는 난다.**
다만 나는 조건이 "같은 행의 동시 수정"이 아니다.

| 상황 | 결과 |
|---|---|
| 행이 남아 있는 채로 양쪽이 같은 행을 수정 | **예외 없음.** 뒤쪽 UPDATE 가 앞쪽 커밋까지 기다렸다가 성공하고, 한쪽 변경이 조용히 사라진다(lost update) |
| 수정 · 삭제하려던 행을 상대가 먼저 지움 (UPDATE · DELETE 처리 건수 0) | **낙관적 락 예외** |
| 생성형 `@Id` 의 detached 엔티티를 `save()` 했는데 그 행이 없음 | **낙관적 락 예외** |

Hibernate 는 버전 유무와 무관하게 엔티티 UPDATE · DELETE 마다 1 건 처리를 기대하고, 0 건이면 `StaleStateException` → `StaleObjectStateException` 을 던진다.
스프링이 이것을 `ObjectOptimisticLockingFailureException` 으로 바꾼다. 버전이 없으면 WHERE 절이 키뿐이라, 0 건이 되는 경우는 사실상 그 행이 없어졌을 때다.

버전 필드 없이 운영하다 낙관적 락 예외를 겪고 재시도로 처리했다는 경험은 이 결과와 맞는다.
원인은 필드 동시 수정이 아니라 삭제가 낀 경합(행 삭제, 자식 행 일괄 삭제 · 교체)이나 merge 경로였을 가능성이 높다. 어느 쪽이었는지는 당시 로그가 있어야 확정할 수 있다(확인 필요).

## 행 하나를 양쪽에서 거의 동시에 수정하면

"거의 동시"는 두 트랜잭션이 실제로 겹친 상태(앞쪽이 UPDATE 를 보내고 커밋하기 전에 뒤쪽이 UPDATE 를 보냄)로 만들고, 뒤쪽이 잠금을 기다리는 것을 `pg_blocking_pids()` 로 확인했다.
예외 체인은 `바깥 ← 안쪽` 순서다. 증거 열의 이름은 [증거 파일](#증거-파일)의 테스트 메서드다.

| 수정 방식 | 결과 | 받는 예외 | 증거 |
|---|---|---|---|
| 변경 감지 UPDATE 끼리, 서로 다른 컬럼 (기본 격리수준 READ COMMITTED) | 예외 없음. 뒤쪽이 기다렸다가 성공, 전 컬럼 UPDATE 라 앞쪽 변경이 사라진다 | 없음 | T1-a · T1-b, R1-b |
| 〃 같은 컬럼 | 예외 없음. 나중에 커밋한 값이 남는다 | 없음 | T1-c, R1-c |
| 서비스 `update` 를 두 스레드가 200 회 동시 호출 | 예외 0 건. 거의 매 회 한쪽 변경이 사라졌다(실행마다 다르다. 관측한 범위는 200 회 중 190~200 회) | 없음 | R1-d |
| 호출하는 메서드에 `@Transactional` 을 걸고 그 안에서 조회 → 수정 | 예외 없음. 위와 같다([아래](#호출하는-메서드에-transactional-이-있으면-뒤-요청이-기다리나)) | 없음 | R10-a · R10-b |
| 잠가 읽기(`FOR NO KEY UPDATE NOWAIT`) 후 수정 | 뒤쪽이 기다리지 않고 바로 실패. 잠금이 풀린 뒤 다시 부르면 성공하고 변경이 보존된다 | `CannotAcquireLockException ← LockTimeoutException ← PSQLException` (SQLState 55P03) | R2-a |
| 한쪽은 잠가 읽기, 다른 쪽은 잠금 없는 `update` | 예외 없음. 잠금 없는 쪽이 UPDATE 에서 기다렸다가 덮어쓴다 | 없음 | R2-b |
| 격리수준을 REPEATABLE READ 로 올림 | 뒤쪽 실패. 변경은 보존되지만 낙관적 락 예외가 아니다 | `CannotAcquireLockException ← LockAcquisitionException ← BatchUpdateException ← PSQLException` (SQLState 40001) | R7, T2-d |
| `@Version` 추가 (대조군) | 뒤쪽 실패 | `ObjectOptimisticLockingFailureException ← StaleObjectStateException ← StaleStateException` | T9-a |
| `@OptimisticLocking(DIRTY)` + `@DynamicUpdate`, 같은 컬럼 | 뒤쪽 실패. WHERE 절에 변경 전 값이 붙는다 | 〃 | T7-a |
| 〃 서로 다른 컬럼 | 예외 없음. 두 변경이 모두 남는다 | 없음 | T7-b |
| `@OptimisticLocking(ALL)` + `@DynamicUpdate`, 서로 다른 컬럼 | 뒤쪽 실패 | 〃 | T7-c |
| `@DynamicUpdate` 만, 서로 다른 컬럼 | 예외 없음. 엔티티를 읽어 그 자리에서 고치면 두 변경이 모두 남는다. 미리 받아 둔 모델로 덮어쓰는 방식에서는 여전히 사라질 수 있다([아래](#참조-방식-도메인-층에서-달라지는-점)) | 없음 | T1-d, R9-a · R9-b |

버전 없는 엔티티의 UPDATE 는 `update … set <전 컬럼> where id=?` 이다. 뒤쪽 UPDATE 는 앞쪽이 커밋하면 같은 키로 다시 매치되어 1 건 처리되므로 Hibernate 가 이상을 알 방법이 없다.
체인의 `BatchUpdateException` 은 JDBC 배치로 나간 문장이 SQL 오류로 실패했을 때만 낀다(배치를 끄면 없다).

## 호출하는 메서드에 `@Transactional` 이 있으면 뒤 요청이 기다리나

기다리지 않는다. `@Transactional` 은 메서드를 한 트랜잭션으로 묶을 뿐 호출을 줄 세우지 않는다.
두 호출은 각자 트랜잭션을 열어 동시에 진행하고, 기다림은 같은 행에 UPDATE 를 보내는 순간에만 생긴다. 그때는 이미 둘 다 옛 값을 읽은 뒤다.

앱 서비스 메서드 하나에 `@Transactional` 을 걸고 그 안에서 조회 → 수정을 하게 한 뒤, 두 스레드가 같은 주문의 서로 다른 컬럼을 동시에 고치도록 200 회 불렀다(R10).

| 메서드 | 뒤쪽 호출이 기다리는 곳 | 200 회 동시 호출 결과 | 증거 |
|---|---|---|---|
| `@Transactional` 만 | 조회는 바로 끝나고 UPDATE 에서만 기다린다 | 예외 0 건. 거의 매 회 한쪽 변경이 조용히 사라졌다 | R10-a · R10-b |
| `@Transactional` + 잠가 읽기(`SELECT … FOR NO KEY UPDATE`, 대기) | 조회에서 기다렸다가 상대가 커밋한 값을 읽는다 | 예외 0 건. 200 회 모두 두 변경이 남았다 | R10-c · R10-d |
| `@Transactional(isolation = REPEATABLE_READ)` | UPDATE 에서 기다린 뒤 실패한다 | 조용히 사라진 변경 0 회. 겹친 회차마다 한쪽이 `CannotAcquireLockException`(SQLState 40001)으로 실패했다 | R10-e |

"뒤 요청이 앞 요청을 기다렸다가 최신 값으로 처리"되게 하려면 잠가 읽기가 필요하다. 참조 방식의 도메인 서비스는 잠가 읽되 기다리지 않는(NOWAIT) 쪽이라, 겹치면 뒤쪽이 바로 실패한다(R2-a).

## 삭제나 생성이 끼면

| 상황 | 결과 | 받는 예외 | 증거 |
|---|---|---|---|
| 읽어 둔 행을 상대가 지운 뒤 수정 (UPDATE 0 건) | 실패 | `ObjectOptimisticLockingFailureException ← StaleObjectStateException ← StaleStateException` (이하 "0 건 체인") | T2-a · T2-c · T2-e, R3-a · R3-b |
| 읽어 둔 행을 상대가 지운 뒤 삭제 (DELETE 0 건) | 실패 | 0 건 체인 | T3-a · T3-c, R3-d(ii) |
| 상대의 삭제가 커밋된 **뒤에** 호출을 시작 | 수정은 조회에서 실패, `deleteById` 는 아무 일도 하지 않는다 | 수정: `ObjectRetrievalFailureException` / 삭제: 없음 | R3-c, T3-b · R3-d(i) |
| 자식 행을 한쪽이 지우고(orphanRemoval, 파생 삭제 쿼리) 다른 쪽이 수정 · 삭제 | 실패 | 0 건 체인 | T4-a · T4-b · T4-c, R4-a · R4-b · R4-c(1) · R4-d(1) |
| 자식 행을 지우고 **같은 키**로 다시 넣은 뒤 상대가 옛 행을 수정 | 예외 없음. 새 행을 덮어쓴다 | 없음 | R4-d(2) |
| `save()`(merge)가 UPDATE 를 예약한 사이 상대가 삭제 | 실패 | 0 건 체인 | R5-c |
| 생성형 `@Id` 의 detached 엔티티를 `save()`, 행 없음 | SQL 을 보내기 전 merge 단계에서 실패 | `ObjectOptimisticLockingFailureException ← StaleObjectStateException` | T5-a · T5-b, R6-a |
| 키를 직접 넣는 엔티티를 `save()`, 행 없음 | 예외 없음. 다시 INSERT 된다 | 없음 | T5-c, R6-c |
| 이미 있는 키로 `save()` | 예외 없음. SELECT 후 UPDATE 로 덮어쓴다 | 없음 | R5-a |
| 같은 새 키로 양쪽이 동시에 `save()` | 뒤쪽 실패. 낙관적 락 예외가 아니다 | `DataIntegrityViolationException ← ConstraintViolationException ← BatchUpdateException ← PSQLException` (SQLState 23505) | R5-b |
| 선택적 보조 테이블(`@SecondaryTable`)의 행만 없음 | 예외 없음. UPDATE 0 건 뒤 `insert … on conflict do nothing` 으로 채운다 | 없음 | T8-a · T8-b |
| 0 건 체인으로 실패한 호출을 새 트랜잭션에서 재시도 | 조회에서 실패한다(행이 없다) | `ObjectRetrievalFailureException` | R8 |

## 가설별 판정

전달받은 검증 과제의 가설 H1~H6 에 대한 판정이다. 판정 범위는 [검증 환경](#검증-환경)의 한 조합이다.

| 가설 | 판정 | 근거 |
|---|---|---|
| H1. `@Version` 이 없어도 UPDATE · DELETE 처리 건수가 0 이면 예외가 난다 | **참** | T2-a · c · e(배치 0 · 20 · 1000), T3-a · c, T4, T8-c, R3 · R4 · R5-c · R6-b |
| H2. 서로 다른 필드를 동시에 수정하는 것만으로는 예외가 나지 않는다(lost update) | **참** | T1-a · b · c, R1-a · b · c · d |
| H3. 실제 예외의 주원인은 DELETE 경합이다 | **참** (버전도 낙관적 락 설정도 없는 엔티티에서 재현된 낙관적 락 예외는 모두 "행이 없어진 경우"였다. 운영 원인의 확정은 아니다) | T2 · T3 · T4, R3 · R4 · R5-c · R6-b |
| H4. Hibernate 6.6 부터 생성형 `@Id` detached merge 가 행이 없으면 예외를 던진다 | **7.4.15 에서 참**. 6.4 이하에서 INSERT 였는지는 판정 불가(실행하지 않음) | T5-a · b · c, R6-a · c |
| H5. MySQL `useAffectedRows=true` 에서 값이 같은 UPDATE 는 0 건으로 집계되어 예외가 난다 | **판정 불가** (MySQL 은 범위 밖). PostgreSQL 은 값이 같아도 1 건이고, 변경 감지는 값이 같으면 UPDATE 를 보내지 않는다 | T6-a · b · c |
| H6. 선택적 보조 테이블의 0 건은 예외가 아니다 | **참** | T8-a · b, 대조 T8-c |

근거가 되는 코드(이 저장소가 쓰는 버전 기준):

- Hibernate 7.4.15 `org.hibernate.jdbc.Expectations.checkBatched` · `checkNonBatched` — 기대 건수보다 적으면 `StaleStateException`
- Hibernate 7.4.15 `ModelMutationHelper.identifiedResultsCheck`(배치 아님) · `AbstractMutationCoordinator.staleObjectStateException`(배치) — 엔티티와 키를 붙여 `StaleObjectStateException` 으로 감싼다
- Hibernate 7.4.15 `DefaultMergeEventListener.entityIsDetached` — 행이 없고 생성형 키(또는 버전)면 `StaleObjectStateException`, 키를 직접 넣는 엔티티면 새 엔티티로 보고 INSERT
- Spring Framework 7.1 `org.springframework.orm.jpa.hibernate.HibernateExceptionTranslator.convertHibernateAccessException` — `StaleObjectStateException` · `StaleStateException` → `ObjectOptimisticLockingFailureException`

## 예외의 모양

- **메시지는 배치 여부로 갈린다.** 클래스 체인은 같다.
  - JDBC 배치(20 · 1000): `Batch update returned unexpected row count from update 0 (expected row count 1 but was 0) [<SQL>] for entity [<엔티티> with id '<키>']`
  - 배치 끔(0), 그리고 `@DynamicUpdate` 엔티티(배치를 켜도 배치로 나가지 않는다): `Unexpected row count (expected row count 1 but was 0) [<SQL>] for entity […]`
- **어디서 flush 했느냐에 따라 바깥 예외가 다르다.** 커밋과 리포지토리(`flush()` · `saveAndFlush()`)는 스프링 예외로 바뀌고(T2-a · T2-e),
  `EntityManager.flush()` 를 직접 부르면 JPA `jakarta.persistence.OptimisticLockException` 이 그대로 온다(T2-b).
- **버전 충돌과 클래스 · 메시지 형식이 같다**(T9-b). Hibernate 7.4 는 메시지에 SQL 을 싣기 때문에 WHERE 절의 `version=?` 유무로만 구분된다.
- **Hibernate 통계**(`optimisticFailureCount`)는 배치를 끈 경우에만 이 실패를 센다. 배치 20 · 1000 에서는 같은 예외가 나도 증가하지 않는다(T2-f).

## 참조 방식 도메인 층에서 달라지는 점

`lab-refstyle` 은 참조 프로젝트의 도메인 모듈 방식을 옮긴 것이다: 키를 호출하는 쪽이 채우고, 테이블 사이에 연관관계가 없고,
서비스가 불변 모델을 주고받으며 수정은 `조회 → 매퍼가 수정 가능한 컬럼 전부를 모델 값으로 덮어쓰기 → 변경 감지` 다.

- **두 `update` 가 겹치지 않아도 변경이 사라진다**(R1-a). 모델을 받아 둔 시점과 `update` 를 부르는 시점 사이에 상대가 커밋하면, 모델에 든 옛 값이 그대로 덮어쓴다.
- **잠가 읽기는 모든 쓰기 경로가 거칠 때만 의미가 있다**(R2-b). 도메인 서비스가 행을 잠가도 층 서비스 `update` 는 잠금 없이 읽고, UPDATE 에서 기다렸다가 덮어쓴다.
- **자식 행 일괄 삭제가 0 건 예외의 유력한 경로다**(R4). 파생 삭제 쿼리(`deleteAllBy…`)는 행을 SELECT 한 뒤 행마다 DELETE 를 보내므로, 그사이 상대가 같은 행을 지웠거나 그 행을 수정 중이었다면 한쪽이 0 건 체인으로 실패한다.
- **`create` 는 merge 다**. 이미 있는 키는 예외 없이 덮어쓰고(R5-a), 지워진 키는 다시 INSERT 한다(R6-c). 생성형 키 엔티티만 지워진 id 에서 예외가 난다(R6-a).
- **0 건 체인을 재시도하면 조회 실패가 된다**(R8). 행이 없어졌기 때문이다. 재시도로 성공하는 것은 잠금 실패(R2-a)쪽이다.
- **`@DynamicUpdate` 는 변경 유실을 줄이지만 없애지 못한다**(R9, 참조 방식에 `@DynamicUpdate` 만 더한 대조군).
  - 양쪽이 같은 시점의 값을 읽은 채 겹치면 UPDATE 가 자기가 바꾼 컬럼만 SET 해서 두 변경이 모두 남는다(R9-b). 200 회 동시 호출에서 대부분이 그랬다(R9-c: 실행마다 다르다. 관측한 범위는 185~200 회). 같은 각본의 R1-d 는 거의 매 회 한쪽이 사라졌다.
  - 모델을 받아 둔 뒤 상대가 먼저 커밋하면, `update` 가 새로 읽은 행과 모델의 옛 값이 달라 그 컬럼도 "바뀐 컬럼"이 되고 옛 값으로 덮어쓴다(R9-a).

## 예상과 달랐던 관측

- 0 건 체인에는 `StaleObjectStateException` 과 `StaleStateException` 이 **둘 다** 있다. 메시지에 `Row was updated or deleted by another transaction` 문구가 없고 처리 건수와 SQL 이 적힌다. 그 문구는 merge 경로(T5-a, R6-a)에서만 나온다.
- T7-b: `@OptimisticLocking(DIRTY)` 는 서로 다른 컬럼의 동시 수정을 막지 않는다. WHERE 절에 **바뀐 컬럼의 변경 전 값만** 들어가기 때문이다.
- T8-b: 선택적 보조 테이블은 0 건을 넘기는 데서 그치지 않고 INSERT 로 행을 다시 만든다.
- T2-f: Hibernate 통계가 배치에서는 이 실패를 세지 않는다.
- R5-b: 유니크 위반은 `DuplicateKeyException` 이 아니라 `DataIntegrityViolationException` 으로 온다.
- R1-d: 변경 유실이 가끔이 아니라 거의 매 회 났다. 두 `get` 이 상대의 `update` 커밋보다 먼저 끝나기 때문이다.

## 검증 환경

| 항목 | 값 |
|---|---|
| Spring Boot | 4.2.0 (Spring Framework 7.1.0, Spring Data JPA 4.2.0) |
| Hibernate ORM | 7.4.15.Final |
| DB | PostgreSQL 17.6 (Docker), pgjdbc 42.7.14 |
| JDK · 빌드 | JDK 25 (toolchain), Gradle 9.9.3 |
| 격리수준 | PostgreSQL 기본값 READ COMMITTED (T2-d · R7 · R10-e 만 REPEATABLE READ) |
| `hibernate.jdbc.batch_size` | 1000 (참조 설정). 대조군 0 · 20 |
| 그 밖의 참조 설정 | `order_inserts` · `order_updates` 켬, 커넥션 auto-commit 끔, pgjdbc `reWriteBatchedInserts=true`, open-in-view 끔 |
| JDBC URL 옵션 | `useAffectedRows` 는 MySQL Connector/J 전용이라 해당 없음 |
| 저장 방식 | 변경 감지 flush 와 `save()`(merge) 둘 다 |

설정은 [`lab-support/src/main/resources/application.yml`](lab-support/src/main/resources/application.yml) 하나에 있다.

## 실행 방법

Docker 와 bash(Windows 는 Git Bash)만 있으면 된다. 호스트에 JDK 가 없어도 된다. 저장소 루트에서:

```bash
local/verify-in-docker.sh
```

PostgreSQL 17 컨테이너를 새로 띄우고 JDK 25 컨테이너에서 전체 테스트를 돌린 뒤, 증거를 `evidence/` 에 남긴다.
처음 한 번은 컨테이너 안에서 Gradle 과 의존성을 내려받느라 몇 분 걸린다.

호스트에서 돌릴 때(JDK 25 필요):

```bash
docker compose -f local/docker-compose.yml up -d --wait pgsql   # DB 만 띄운다 (127.0.0.1:15432)
source local/use-jdk25.sh && ./gradlew test                     # 전체
source local/use-jdk25.sh && ./gradlew :lab-refstyle:test --tests '*R1*'
docker compose -f local/docker-compose.yml --profile verify down   # 내린다 (-v 를 붙이면 컨테이너용 Gradle 캐시도 지운다)
```

어느 쪽으로 돌리든 돌린 테스트의 `evidence/` 파일은 그 실행 결과로 덮어써진다.

검증용 DB 는 비밀번호 없이(trust 인증) 뜬다. 데이터는 메모리(tmpfs)에만 있고 포트는 127.0.0.1 에만 연다. 저장소에 자격증명을 두지 않으려는 구성이며, 공유 · 원격 DB 에는 쓰지 않는다.

## 저장소 구성

| 경로 | 내용 |
|---|---|
| `lab-support` | 공용 설정(`application.yml`), 리포지토리 확장(`get` · `getForUpdate`), 테스트 도구(`src/testFixtures`) |
| `lab-classic` | 일반 JPA 형태(생성형 `@Id`, `@OneToMany` + orphanRemoval, `@SecondaryTable`, `@Version` 대조군)의 시나리오 T1~T9 |
| `lab-refstyle` | 참조 방식 도메인 층(entity · model · mapper · repository · service + 도메인 서비스)의 시나리오 R1~R8, `@DynamicUpdate` 대조군 R9, `@Transactional` 앱 서비스 R10 |
| `local/` | `docker-compose.yml`(PostgreSQL 17 + 테스트 실행기), `verify-in-docker.sh`, `use-jdk25.sh`, `lane.sh` |
| `evidence/` | 테스트별 증거 |
| `docs/` | 보고용 덱(pptx)과 생성 스크립트 `build_decks.py`. 덱의 수치는 스크립트에 옮겨 적은 값이라 `evidence/` 를 다시 만들어도 따라 바뀌지 않는다 |
| `AGENTS.md` | 이 저장소에서 작업하는 AI 에이전트용 규칙(시나리오 추가 방법, 실행 시 주의점) |

테스트 도구(`lab.optlock.testkit`):

- `TxActor` — 트랜잭션 하나를 전용 스레드에서 돌리는 배우. 테스트가 두 트랜잭션의 단계 순서를 정한다. 테스트 메서드에 `@Transactional` 을 쓰지 않는다.
- `PendingStep.awaitBlockedBy` — 잠금 대기를 sleep 이 아니라 `pg_stat_activity` · `pg_blocking_pids()` 로 확인한다.
- `Evidence` · `ExceptionChain` — 기대한 예외의 cause 체인 전체를 단언하고 증거 파일에 남긴다.
- `local/lane.sh <이름> <gradle 인자>` — 빌드 산출물 디렉터리를 나눠 같은 폴더에서 여러 빌드(호스트 · Docker)를 함께 돌릴 수 있게 한다.

## 증거 파일

- `evidence/<모듈>/<테스트 클래스>/<테스트 메서드>.log` — 실행 환경, 각본 메모, 스레드별 SQL · 바인딩 값 · JDBC 배치 로그, 예외 체인과 스택트레이스 전문
- `evidence/<모듈>/<테스트 클래스>/_context-startup.log` — 테이블 생성 DDL
- `evidence/<모듈>/SUMMARY.md` — 테스트별 결과와 기록된 예외 체인: [lab-classic](evidence/lab-classic/SUMMARY.md) · [lab-refstyle](evidence/lab-refstyle/SUMMARY.md) · [lab-support](evidence/lab-support/SUMMARY.md)
- `evidence/postgres-server.log` — DB 서버가 받은 SQL 과 오류, 잠금 대기 로그(`still waiting for ShareLock on transaction …`)
- `evidence/lab-refstyle/REPORT.md` — R1~R8 을 구현한 작업자의 상세 보고(R9 추가 전 시점의 기록)

위 표의 시나리오 이름으로 테스트를 찾는 법:

- `lab-classic`: 메서드 이름이 시나리오 번호로 시작한다. T2-a 는 `t2a_…`.
- `lab-refstyle`: 클래스가 시나리오 번호(`R1…Test`)이고 메서드가 갈래로 시작한다. R1-a 는 `a_…`, R3-d(ii) 는 `d2_…`, R4-c(1) 은 `c1_…`. 갈래가 없는 R7 · R8 은 클래스 안의 메서드 전부다.
- 배치 크기별로 도는 시나리오는 클래스가 나뉘어 있고 같은 메서드를 갖는다. T2 는 `…BatchOffTest` · `…Batch20Test` · `…Batch1000Test`, R3 · R4 · R5 는 `…BatchOffTest` · `…Batch1000Test`.

## 한계와 미검증 항목

- **Hibernate 버전 매트릭스를 돌리지 않았다.** 실행한 것은 7.4.15 하나다. 5.6 · 6.4 · 6.6 에서 결과가 갈리는 지점(H4 의 6.4 이하 동작, 메시지 형식)은 확인 필요.
- **MySQL 은 범위 밖이다.** H5(`useAffectedRows`)와 MySQL REPEATABLE READ 에서의 동작은 판정하지 않았다.
- 운영에서 실제로 어떤 경로였는지는 이 저장소로 알 수 없다. 당시 예외 메시지에 찍힌 SQL(`update` 인지 `delete` 인지, 어느 테이블인지)이 단서가 된다.
- R1-d 의 유실 횟수처럼 실행마다 달라지는 값은 단언하지 않고 증거에 기록만 했다.
