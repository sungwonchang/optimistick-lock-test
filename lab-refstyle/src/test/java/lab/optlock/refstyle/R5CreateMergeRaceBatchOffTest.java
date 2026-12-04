package lab.optlock.refstyle;

import lab.optlock.testkit.LabProps;
import lab.optlock.testkit.LabTest;

/** R5 — JDBC 배치를 끈 대조군. */
@LabTest(properties = LabProps.JDBC_BATCH_OFF)
class R5CreateMergeRaceBatchOffTest extends R5CreateMergeRaceScenarios {

    @Override
    protected boolean jdbcBatching() {
        return false;
    }
}
