-- 문의 답변 알림을 앱 안 알림 목록에도 남긴다. (1.4.0)
--  - 방과 상관없는 알림(문의 답변)은 room_id 가 NULL 이다.
--  - 알림 종류 INQUIRY_ANSWERED, 이동 대상 INQUIRY 추가
ALTER TABLE notifications
  MODIFY room_id BIGINT UNSIGNED NULL COMMENT '알림이 생긴 방 (문의 답변처럼 방과 상관없는 알림은 NULL)',
  MODIFY type ENUM('ITEM_EXPIRY','CLEANING_DUE','SCHEDULE_START','EXPENSE_SHARE','EXPENSE_SETTLED','CLEANING_REASSIGNED','INQUIRY_ANSWERED') NOT NULL COMMENT '알림 종류',
  MODIFY target_type ENUM('ITEM','SCHEDULE','CLEANING_TASK','EXPENSE','INQUIRY') NULL COMMENT '이동할 대상 종류';
