package com.forge.modules.screen.dto;

/** 运行时仅使用发布后的配置。 */
public record ScreenRuntimeResponse(String code, String name, String config, String theme) {}
