package com.forge.modules.ai.agent.job;

import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentRun;

import java.util.Map;

/**
 * AI Agent 定时任务服务：ai_agent_job CRUD 与 sys_job 调度联动
 */
public interface AiAgentJobService {

    /** 按当前用户选中的租户查询任务。 */
    Map<String, Object> pageJobs(String jobName, String agentCode, Integer status, int pageNum, int pageSize);

    /** 新建时生成系统调度和所属租户，忽略外部传入的运行关联。 */
    void addJob(AiAgentJob job);

    /** 编辑当前租户内空闲的任务，不能覆盖执行关联。 */
    void updateJob(Long id, AiAgentJob job);

    /** 更新启停状态，停用后取消未领取的周期执行。 */
    void changeStatus(Long id, Integer status);

    /** 删除空闲任务和对应的系统调度。 */
    void deleteJob(Long id);

    /**
     * 立即执行一次（同步返回 run 结果）
     */
    AiAgentRun runOnce(Long id);
}
