package lab.optlock.refstyle;

import lab.optlock.testkit.LabProps;
import lab.optlock.testkit.LabTest;

/** R4 — JDBC 배치를 끈 대조군. */
@LabTest(properties = LabProps.JDBC_BATCH_OFF)
class R4OrderLineRaceBatchOffTest extends R4OrderLineRaceScenarios {

    @Override
    protected boolean jdbcBatching() {
        return false;
    }
}
