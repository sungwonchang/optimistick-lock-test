package lab.optlock.testkit;

/** {@link LabTest#properties()} 에 넣는 설정 조각. 기본값은 {@code application.yml}(참조 프로젝트와 같은 값)이다. */
public final class LabProps {

    /** JDBC 배치를 끈다. 기본값은 참조 프로젝트와 같은 1000 이다. */
    public static final String JDBC_BATCH_OFF = "spring.jpa.properties.hibernate.jdbc.batch_size=0";

    /** 전달 문서가 대조군으로 든 배치 크기 20. */
    public static final String JDBC_BATCH_20 = "spring.jpa.properties.hibernate.jdbc.batch_size=20";

    private LabProps() {
    }
}
