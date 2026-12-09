-- J08 真实联调发现：companies.products 在 V1 中定义为 JSONB，但整条链路（API DTO、实体、
-- MyBatis 映射、Vue 表单）都把它当作普通字符串（逗号分隔的产品列表）处理，非 NULL 写入时
-- PostgreSQL 报「字段 products 的类型为 jsonb，但表达式的类型为 character varying」(500)。
-- NULL 写入不受影响，因此单元/集成测试未暴露；真实浏览器建公司（带产品文本）才触发。
-- 统一为 TEXT：列语义与代码一致，无需在映射层做 jsonb 转换。
ALTER TABLE companies ALTER COLUMN products TYPE text USING products::text;
