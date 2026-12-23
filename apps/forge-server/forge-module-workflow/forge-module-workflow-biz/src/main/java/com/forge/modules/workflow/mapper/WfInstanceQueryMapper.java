package com.forge.modules.workflow.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.workflow.framework.instance.ApprovalEntryRow;
import com.forge.modules.workflow.framework.instance.ReviewTaskRow;
import com.forge.modules.workflow.framework.instance.WorkflowBacklogRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 流程实例合并查询 Mapper（运行中 + 历史 UNION ALL，SQL 分页）
 *
 * 替代 queryAllInstances 的"两侧全量捞取 + 内存排序 + 内存分页"实现。
 *
 * @author forge-admin
 */
@Mapper
public interface WfInstanceQueryMapper {

    /** 审核只接受当前租户实际分配给本人的人工任务，业务单据不取变量快照。 */
    ReviewTaskRow selectReviewTask(@Param("taskId") long taskId, @Param("tenantId") long tenantId,
                                   @Param("engineTenant") String engineTenant, @Param("userId") String userId,
                                   @Param("types") List<Integer> types);

    /**
     * 按绑定实例批量查审批入口。仅在待我审批筛选时传业务前缀，限定本人任务后再由业务侧分页。
     * 两个条件均为空时不返回记录。
     */
    List<ApprovalEntryRow> selectApprovalEntries(@Param("ids") List<Long> ids,
                                                @Param("prefix") String prefix,
                                                @Param("userId") String userId,
                                                @Param("types") List<Integer> types);

    /**
     * 合并查询全部实例（运行中 state 视为 0，历史侧带真实 instance_state/end_time）
     *
     * 筛选条件下推到两侧子查询；排序：priority 优先时先 priority desc 再 create_time desc，否则仅 create_time desc。
     */
    List<Map<String, Object>> selectUnionPage(Page<Map<String, Object>> page,
                                               @Param("startUserId") String startUserId,
                                               @Param("processDefinitionId") Long processDefinitionId,
                                               @Param("processName") String processName,
                                               @Param("businessKey") String businessKey,
                                               @Param("priority") Integer priority,
                                               @Param("title") String title,
                                               @Param("sortByPriority") boolean sortByPriority);

    /** 汇总时间窗口内发起且仍在活动实例表中的流程，租户谓词由现有拦截器添加。 */
    List<WorkflowBacklogRow> selectActiveBacklog(@Param("from") LocalDateTime from,
                                                @Param("through") LocalDateTime through,
                                                @Param("limit") int limit);
}
