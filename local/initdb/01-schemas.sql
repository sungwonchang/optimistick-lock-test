-- 엔티티가 @Table(schema = …) 로 가리키는 스키마. 테이블은 Hibernate 가 엔티티를 보고 만든다(hbm2ddl.auto=create).
CREATE SCHEMA IF NOT EXISTS lab_support;
CREATE SCHEMA IF NOT EXISTS lab_classic;
CREATE SCHEMA IF NOT EXISTS lab_ref;
