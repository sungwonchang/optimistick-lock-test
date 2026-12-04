package lab.optlock.refstyle;

import lab.optlock.testkit.LabTest;

/** R5 — 참조 프로젝트와 같은 JDBC 배치 1000. */
@LabTest
class R5CreateMergeRaceBatch1000Test extends R5CreateMergeRaceScenarios {

    @Override
    protected boolean jdbcBatching() {
        return true;
    }
}
