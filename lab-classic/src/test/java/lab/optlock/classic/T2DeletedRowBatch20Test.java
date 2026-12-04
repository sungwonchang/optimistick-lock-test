package lab.optlock.classic;

import lab.optlock.testkit.LabProps;
import lab.optlock.testkit.LabTest;

/**
 * T2 — JDBC 배치 크기 20({@code batch_size=20}).
 */
@LabTest(properties = LabProps.JDBC_BATCH_20)
class T2DeletedRowBatch20Test extends AbstractT2DeletedRowUpdateTest {

    @Override
    protected boolean isJdbcBatchEnabled() {
        return true;
    }
}
