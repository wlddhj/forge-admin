-- 扩大合同模板纸张方向列，完整保存 9 字符的 LANDSCAPE。保留纵向默认值。
ALTER TABLE `ct_template`
    MODIFY COLUMN `paper_orientation` VARCHAR(9) NOT NULL DEFAULT 'PORTRAIT'
    COMMENT '纸张方向（PORTRAIT:纵向 LANDSCAPE:横向）';
