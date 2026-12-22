package com.forge.modules.workflow.framework;

/** 查找专用投影。发起范围和名单仅供服务端授权判断，不能进入模型输入或查找响应。 */
public record WorkflowProcessFinderRow(Long id, String name, String processKey, Integer version, String description,
                                       Integer useScope, String useScopeUsers) {}
