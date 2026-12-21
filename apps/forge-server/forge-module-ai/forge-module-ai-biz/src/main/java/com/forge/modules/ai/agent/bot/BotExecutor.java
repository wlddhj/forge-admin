package com.forge.modules.ai.agent.bot;

import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Capabilities;
import com.forge.modules.ai.entity.AiBot;

import java.util.Set;

/** 注册时将单个模板与执行策略按输入和结果类型绑定。执行器无请求状态，可供多个租户同时使用。 */
interface BotExecutor<I, R> {
    BotTemplate<I, R> template();
    String sourceName();
    Capabilities capabilities();
    default Set<String> supportedTools() { return Set.of(); }
    int leaseSeconds();

    /** 目录只检查当前查看资格，不能在这里查询业务数据、触发外部请求或消耗额度。 */
    boolean visible();
    boolean canOpen(long tenant, long config);

    /** 保存和每轮运行分别校验，禁止用岗位请求中的字段切换身份类型。 */
    void configure(Long identity, Integer revision);
    void authorize(AiBot bot, long config);

    /** 只为本次已领取的尝试构造输入，工作线程统一负责模型启动、验收和结果提交。 */
    I prepare(BotAttempt attempt);

    /** 单次故障可保留周期。未识别的业务拒绝默认暂停，历史中不记录第三方异常原文。 */
    default String transientFailure(int code) { return null; }
}
