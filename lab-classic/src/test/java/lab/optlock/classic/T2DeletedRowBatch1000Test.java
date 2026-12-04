package lab.optlock.classic;

import lab.optlock.testkit.LabTest;

/**
 * T2 — JDBC 배치 기본값 1000({@code batch_size=1000}).
 */
@LabTest
class T2DeletedRowBatch1000Test extends AbstractT2DeletedRowUpdateTest {

    @Override
    protected boolean isJdbcBatchEnabled() {
        return true;
    }
}
