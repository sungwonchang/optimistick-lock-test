package lab.optlock.refstyle.order.sampleorder.model;

/** 주문 상태. 상수 이름이 곧 코드 값이다. */
public enum SampleOrderStatus {
    ORDERED,
    PAID,
    PREPARING,
    SHIPPED,
    DELIVERED,
    CANCELLED,
}
