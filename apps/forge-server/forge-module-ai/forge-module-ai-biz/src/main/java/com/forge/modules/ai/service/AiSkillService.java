package com.forge.modules.ai.service;

import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.dto.skill.SkillDtos;

/** 技能生命周期管理。平台和租户范围各自校验身份并使用独立存储。 */
public interface AiSkillService {
    /** 按编码、名称与工作稿状态筛选。目录页上限与管理端分页组件一致，为 1000 条。 */
    SkillDtos.PageResult page(String keyword, String state, int pageNum, int pageSize);

    /** 查询正文、试跑报告、历史发布版和审核轨迹。 */
    SkillDtos.Detail detail(long id);

    /** 根据脱敏需求生成可编辑的建议，仅记录 Agent 运行，不创建或修改技能。 */
    AgentOutcome.View<SkillDtos.Content> generate(SkillDtos.Generate request);

    /** 新建草稿，编码在所属范围唯一，不可与内置技能重复。 */
    Long create(SkillDtos.Draft request);

    /** 基于当前修订号保存。正文变更后清除原有试跑和审核资格。 */
    void edit(long id, SkillDtos.Draft request);

    /** 在业务事务之外对固定样例试跑，修订变化则不接受过期结果。 */
    SkillDtos.Trial trial(long id, int revision);

    /** 仅有对应试跑报告的工作稿可送审。 */
    void submit(long id, int revision);

    /** 审核指定指纹，作者及提交人不得自审。 */
    void review(long id, SkillDtos.Review request);

    /** 将已审核内容发布为新版本，已有绑定保持原样。 */
    String publish(long id, int revision);

    /** 读取指定版本的全局引用和最小在途运行清单。 */
    SkillDtos.Impact impact(long id, String ref);

    /** 停止新绑定和新运行。紧急撤回同时取消仍在等待或执行中的运行。 */
    void retire(long id, String ref, SkillDtos.Retirement request, boolean withdraw);
}
