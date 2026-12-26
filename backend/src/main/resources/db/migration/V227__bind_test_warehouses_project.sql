-- V227: 为 V3.1 测试云仓补齐园区归属 (project_id = 3)，修复云仓端进入报价体系报「云仓未归属当前园区或无权访问」

UPDATE crm_warehouse
   SET project_id = 3,
       version = version + 1,
       update_time = NOW()
 WHERE deleted = 0
   AND project_id IS NULL
   AND code IN ('WH-TEST-01', 'WH-TEST-02', 'WH-TEST-B');

UPDATE crm_warehouse_dispatch_ext e
  JOIN crm_warehouse w ON w.id = e.warehouse_id
   SET e.project_id = 3,
       e.updated_at = NOW()
 WHERE w.deleted = 0
   AND w.code IN ('WH-TEST-01', 'WH-TEST-02', 'WH-TEST-B')
   AND (e.project_id IS NULL OR e.project_id <> 3);
