package com.forge.modules.workflow.dto.bizview;

import java.util.List;

/**
 * 业务模块为单据详情补充的只读分组。仅传允许在工作流中公开的字段，顺序与页面一致。
 * @param title 分组名称，例如「合同变量」
 * @param fields 依次显示的字段，空分组不展示
 */
public record WfBizViewSection(String title, List<WfBizViewField> fields) {
}
