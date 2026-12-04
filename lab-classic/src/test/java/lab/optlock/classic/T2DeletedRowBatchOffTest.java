package lab.optlock.classic;

import lab.optlock.testkit.LabProps;
import lab.optlock.testkit.LabTest;

/**
 * T2 — JDBC 배치 끔({@code batch_size=0}).
 */
@LabTest(properties = LabProps.JDBC_BATCH_OFF)
class T2DeletedRowBatchOffTest extends AbstractT2DeletedRowUpdateTest {

    @Override
    protected boolean isJdbcBatchEnabled() {
        return false;
    }
}
