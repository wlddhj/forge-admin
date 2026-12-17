package com.forge.modules.ai.agent.evaluation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition.Context;
import com.forge.modules.ai.dto.agent.Evaluation.Checkpoint;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.mapper.AiEvaluationItemMapper;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 评测工作线程与管理请求共用的租户边界及检查点事务。 */
@Service
@RequiredArgsConstructor
public class EvaluationStore {
    private final TenantProperties tenants;
    private final AiEvaluationSetMapper sets;
    private final AiEvaluationBatchMapper batches;
    private final AiEvaluationItemMapper items;

    /** 不允许忽略租户的系统上下文访问样本和报告。 */
    public long tenant() {
        return TenantSkillScope.checkUser(tenants);
    }

    /** 按明确的修订编号读取，永远不替换成最新版本。 */
    public AiEvaluationSet dataset(long id) {
        var row = sets.selectOne(new LambdaQueryWrapper<AiEvaluationSet>()
                .eq(AiEvaluationSet::getTenantId, tenant()).eq(AiEvaluationSet::getId, id));
        if (row == null) throw new BusinessException(404, "评测集版本不存在");
        return row;
    }

    /** 复核和发布共用批次行锁，保证读取门槛时人工结论不会改变。 */
    public AiEvaluationBatch batch(long id, boolean lock) {
        var row = batches.selectOne(new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, tenant()).eq(AiEvaluationBatch::getId, id)
                .last(lock, "FOR UPDATE"));
        if (row == null) throw new BusinessException(404, "评测批次不存在");
        return row;
    }

    /** 短事务抢占单侧结果。并发点击不重复调用模型，进程中断后最多等一分钟即可重新评分。 */
    @Transactional(rollbackFor = Exception.class)
    public AiEvaluationItem claim(long batch, long item, LocalDateTime until) {
        long tenantId = tenant();
        if (items.update(new LambdaUpdateWrapper<AiEvaluationItem>()
                .eq(AiEvaluationItem::getTenantId, tenantId).eq(AiEvaluationItem::getBatchId, batch)
                .eq(AiEvaluationItem::getId, item).ne(AiEvaluationItem::getOutcome, "FAILED")
                .isNull(AiEvaluationItem::getVerdict).isNull(AiEvaluationItem::getJudgeJson)
                .and(q -> q.isNull(AiEvaluationItem::getJudgeUntil)
                        .or().lt(AiEvaluationItem::getJudgeUntil, LocalDateTime.now()))
                .set(AiEvaluationItem::getJudgeUntil, until)) != 1) {
            throw new BusinessException(409, "该回答不可评分、已评分或正在处理，请刷新报告");
        }
        return items.selectById(item);
    }

    /** 失败只释放本次占用。人工已提交或占用已过期时，迟到的裁判回复无权改写报告。 */
    @Transactional(rollbackFor = Exception.class)
    public void finish(long batch, long item, LocalDateTime until, String result) {
        int changed = items.update(new LambdaUpdateWrapper<AiEvaluationItem>()
                .eq(AiEvaluationItem::getTenantId, tenant()).eq(AiEvaluationItem::getBatchId, batch)
                .eq(AiEvaluationItem::getId, item).eq(AiEvaluationItem::getJudgeUntil, until)
                .isNull(AiEvaluationItem::getJudgeJson)
                .isNull(result != null, AiEvaluationItem::getVerdict)
                .gt(result != null, AiEvaluationItem::getJudgeUntil, LocalDateTime.now())
                .set(AiEvaluationItem::getJudgeUntil, null)
                .set(result != null, AiEvaluationItem::getJudgeJson, result)
                .set(AiEvaluationItem::getUpdateBy, UserContext.getCurrentUserId()));
        if (result != null && changed != 1) throw new BusinessException(409, "结果已变化，裁判意见未写入");
    }

    /** 检查点和单侧结果原子落库。租约失效或用户取消后，迟到的模型响应不能写入。 */
    @Transactional(rollbackFor = Exception.class)
    public void record(AiEvaluationItem item, Context<Checkpoint> context, int done) {
        item.setTenantId(tenant());
        item.setCreateBy(context.userId());
        context.save(done, new Checkpoint(done));
        if (items.insert(item) != 1) throw new BusinessException("评测结果保存失败");
    }
}
