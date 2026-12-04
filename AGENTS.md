# AGENTS.md

`@Version` 없는 JPA 엔티티에서 낙관적 락 예외가 나는지를 테스트로 판정하는 저장소다.
결과와 실행 명령은 [`README.md`](README.md)에 있다. 이 파일은 여기서 작업할 때 지킬 것만 적는다.

## 원칙: 테스트는 관측을 고정한다

이 저장소의 테스트는 "이렇게 동작해야 한다"가 아니라 "이 환경에서 이렇게 동작했다"를 단언한다.
결과가 예상과 다르면 예상에 맞추지 말고 **관측한 예외 체인 · SQL · 최종 값을 그대로 단언**하고, README 의 "예상과 달랐던 관측"에 적는다.

## 실행할 때

명령은 README "실행 방법"에 있다. 거기에 없는 주의점:

- **JDK**: `./gradlew` 앞에 `source local/use-jdk25.sh` 를 붙인다. 기본 `java` 가 17 미만이면 Gradle 이 뜨지 못한다.
- **같은 폴더에서 다른 빌드와 함께 돌 때**: `local/lane.sh <이름> <gradle 인자>` 로 돌린다. 산출물 디렉터리가 `build-lane-<이름>` 으로 나뉜다.
- **`local/verify-in-docker.sh` 는 DB 컨테이너를 새로 만든다.** 다른 테스트가 도는 중이면 그 테스트가 깨지므로, 도는 테스트가 없을 때만 부른다. `evidence/postgres-server.log` 도 이 스크립트만 다시 쓴다.
- **어떤 실행이든 돌린 테스트의 `evidence/` 를 덮어쓴다.** 저장소에 남기는 증거는 `local/verify-in-docker.sh` 전체 실행분이다. 호스트에서 일부만 돌렸다면 마지막에 전체를 다시 돌려 맞춘다.
- **DB 접속**: 127.0.0.1:15432, 비밀번호 없음(trust). 자격증명 파일(`.env`)을 만들지 않는다.
- Docker 가 `timed out dialing Hyper-V socket` 으로 실패하거나 컨테이너 안 다운로드가 멈추면 같은 명령을 다시 실행한다(Rancher Desktop 의 일시 오류).

## 시나리오를 추가할 때

1. **모듈을 고른다.**
   - 일반 JPA 형태의 가설 → `lab-classic` (엔티티 · 리포지토리도 여기에 만든다. 테이블은 `lab_classic` 스키마)
   - 참조 방식 서비스를 통한 호출 → `lab-refstyle` (테이블은 `lab_ref` 스키마)
   - 호출하는 쪽의 트랜잭션 경계(`@Transactional` 메서드 하나에서 조회 → 수정) → `lab-refstyle` 의 `app` 패키지에 앱 서비스 메서드를 더한다
   - 참조 방식에 무언가를 더한 대조군 → `lab-refstyle` 의 `variant.<이름>` 패키지에 층을 새로 만든다
2. **테스트 도구로 쓴다.** 사용법은 `lab-support/src/testFixtures/java/lab/optlock/testkit/` 의 Javadoc, 견본은 `lab-support/src/test/java/lab/optlock/support/selftest/TestKitSelfTest.java` 다.
   - 클래스는 `@LabTest`. 트랜잭션 둘은 `TxActor` 둘로 만들고 순서는 테스트 스레드가 정한다.
   - 준비 데이터는 `actors.inTx(…)` 안에서 넣는다. 커넥션 auto-commit 이 꺼져 있어 트랜잭션 밖의 쓰기는 롤백된다.
   - 잠금 대기는 `PendingStep.awaitBlockedBy(…)` 로 확인한다.
   - 예외는 `Evidence.capture(…)` 로 받아 `ExceptionChain.typesOf(thrown)` 을 `containsExactly` 로 단언하고, 메시지 핵심 문구와 SQLState 도 단언한다.
   - 앱이 받는 스프링 예외는 `commit()` 이나 리포지토리 `flush()` 로 확인한다. `TxActor.flush()` 는 `EntityManager` 를 직접 불러 스프링 변환을 거치지 않는다.
   - 설정을 바꿔 돌릴 때는 `@LabTest(properties = LabProps.…)` 를 쓴다. 시나리오를 추상 클래스에 두고 설정별 하위 클래스를 만든다(`T2…`, `R3…` 참고).
3. **이름을 맞춘다.** `lab-classic` 은 메서드를 시나리오 번호로 시작하고(`t2a_…`), `lab-refstyle` 은 클래스를 번호로(`R3…`), 메서드를 갈래로(`a_…`, `d2_…`) 시작한다. `@DisplayName` 에 무엇을 확인하는지 한 문장으로 적는다.
4. **끝낸다.** 완료 조건:
   - `local/verify-in-docker.sh` 가 BUILD SUCCESSFUL 이고 `evidence/<모듈>/SUMMARY.md` 에 FAILED 가 없다.
   - README 의 결과표 · 가설 판정 · 테스트 건수가 새 `SUMMARY.md` 와 맞다.

## 그대로 두는 것

- **`lab-support/src/main/resources/application.yml` 의 값.** 참조 프로젝트 설정을 옮긴 것이다. 다른 값이 필요하면 테스트의 `properties` 로 준다.
- **`lab-refstyle/src/main` 의 기존 층**(`order`, `memo`). 참조 방식을 옮긴 것이라 동작을 바꾸면 검증 대상이 달라진다. 필요한 것은 추가한다.
- **`evidence/` 의 내용.** 실행으로만 만든다.
- **`docs/` 의 덱.** 수치가 `build_decks.py` 에 옮겨 적혀 있어 증거와 따로 논다. 증거를 다시 만들었으면 덱 수치가 낡았을 수 있다고 사용자에게 알린다.

## 이름과 표기

- 엔티티 · 테이블 · 패키지는 일반화된 이름을 쓴다(`SampleOrder`, `ClassicOrder`). 사내 코드 · 스키마 · 테이블명 · 호스트 · 자격증명은 이 저장소에 넣지 않는다.
- 새 스키마가 필요하면 `local/initdb/01-schemas.sql` 에 더하고 DB 컨테이너를 다시 만든다.
- 문서 · 주석 · `@DisplayName` 은 한국어로 쓴다.
