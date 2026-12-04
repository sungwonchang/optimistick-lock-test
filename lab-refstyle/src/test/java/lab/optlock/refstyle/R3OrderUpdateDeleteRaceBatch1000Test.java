package lab.optlock.refstyle;

import lab.optlock.testkit.LabTest;

/** R3 — 참조 프로젝트와 같은 JDBC 배치 1000. */
@LabTest
class R3OrderUpdateDeleteRaceBatch1000Test extends R3OrderUpdateDeleteRaceScenarios {

    @Override
    protected boolean jdbcBatching() {
        return true;
    }
}
