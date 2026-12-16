package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.entity.AiDocument;
import com.forge.modules.ai.enums.DocumentStatus;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 文档检索工具单测：命中/未命中/片段窗口/通配符转义/仅文件名命中/limit 边界（AC1）
 */
@ExtendWith(MockitoExtension.class)
class DocumentSearchToolTest {

    @Mock
    private AiDocumentMapper documentMapper;

    private static final ToolExecutionContext USER = ToolExecutionContext.of(77L);

    private DocumentSearchTool tool;

    @BeforeEach
    void setUp() {
        tool = new DocumentSearchTool(documentMapper);
    }

    @Test
    void 正文命中返回上下文片段而非整篇() {
        String head = "开头无关内容。".repeat(50);
        String hit = "本季度销售目标为1000万元，达成率85%";
        String tail = "结尾无关内容。".repeat(50);
        when(documentMapper.selectList(any())).thenReturn(List.of(
                doc(1L, "销售报告.pdf", "销售摘要", head + hit + tail)));

        var result = search(Map.of("keyword", "销售目标"));
        var hitRef = result.citations().getFirst();
        assertEquals(head.length() + 4, hitRef.start());
        assertEquals(head.length() + 7, hitRef.end());
        assertFalse(AgentJson.write(result).contains("1000万元"));
        var evidence = tool.resolve(result, USER, 1, List.of(1L)).getFirst();
        assertEquals("content", evidence.matchedField());
        String snippet = evidence.snippet();
        assertTrue(snippet.contains("销售目标"));
        // 片段窗口远小于整篇正文
        assertTrue(snippet.length() < 400);
        assertTrue(snippet.startsWith("…"));
    }

    @Test
    void 文件名命中优先且不附正文片段() {
        when(documentMapper.selectList(any())).thenReturn(List.of(
                doc(2L, "库存管理制度.docx", null, "很长的正文……")));

        var result = search(Map.of("keyword", "库存管理"));
        assertEquals("fileName", result.citations().getFirst().field());
        var evidence = tool.resolve(result, USER, 1, List.of(2L)).getFirst();
        assertEquals("库存管理制度.docx", evidence.snippet());
        assertEquals("[D2:fileName:1-4]", evidence.citation());
    }

    @Test
    void 未命中返回空结果集() {
        when(documentMapper.selectList(any())).thenReturn(List.of());
        var result = search(Map.of("keyword", "不存在"));
        assertTrue(result.citations().isEmpty());
        assertTrue(result.summary().contains("未找到"));
    }

    @Test
    void 超出limit标注溢出() {
        when(documentMapper.selectList(any())).thenReturn(List.of(
                doc(1L, "a.md", null, "目标内容"),
                doc(2L, "b.md", null, "目标内容"),
                doc(3L, "c.md", null, "目标内容")));

        var result = search(Map.of("keyword", "目标", "limit", 2));
        assertEquals(2, result.citations().size());
        assertTrue(result.overflowOmitted());
    }

    @Test
    void 空关键词与null参数拒绝() {
        assertThrows(BusinessException.class, () -> search(Map.of("keyword", " ")));
        assertThrows(BusinessException.class, () -> search(Map.of()));
    }

    @Test
    void LIKE通配符转义() {
        assertEquals("100\\%完成", DocumentSearchTool.escapeLike("100%完成"));
        assertEquals("a\\_b", DocumentSearchTool.escapeLike("a_b"));
        assertEquals("a\\\\b", DocumentSearchTool.escapeLike("a\\b"));
    }

    @Test
    void limit参数边界收敛() {
        when(documentMapper.selectList(any())).thenReturn(List.of());
        search(Map.of("keyword", "x", "limit", 99));   // 收敛到 10
        search(Map.of("keyword", "x", "limit", "3"));  // 字符串数字
        search(Map.of("keyword", "x", "limit", "abc")); // 非法按默认 5
    }

    @Test
    void 工具属性() {
        assertEquals("document_search", tool.name());
        assertFalse(tool.highRisk());
        assertTrue(tool.definition().description().contains("你已上传"));
    }

    @Test
    void 会话用户仅检索本人文档() {
        // 注册 TableInfo 使 Lambda 条件可渲染(复刻 SupervisorTeamParallelTest 做法)
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                AiDocument.class);
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiDocument>> captor =
                org.mockito.ArgumentCaptor.forClass(
                        (Class) com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        when(documentMapper.selectList(captor.capture())).thenReturn(List.of());

        search(Map.of("keyword", "目标"));
        String withUser = captor.getValue().getSqlSegment();
        org.junit.jupiter.api.Assertions.assertTrue(withUser.contains("user_id"), "应含 user_id 条件: " + withUser);

    }

    @Test
    void 定时任务无授权用户时拒绝检索() {
        assertThrows(BusinessException.class, () -> tool.execute(Map.of("keyword", "目标"),
                ToolExecutionContext.of(0L)));
        assertThrows(BusinessException.class, () -> tool.execute(Map.of("keyword", "目标"),
                ToolExecutionContext.UNRESTRICTED));
        org.mockito.Mockito.verifyNoInteractions(documentMapper);
    }

    @Test
    void 上下文语义判定() {
        var ctx = com.forge.modules.ai.agent.tools.ToolExecutionContext.of(77L);
        org.junit.jupiter.api.Assertions.assertTrue(ctx.hasUser());
        org.junit.jupiter.api.Assertions.assertTrue(ctx.limitedToUser(88L));
        org.junit.jupiter.api.Assertions.assertFalse(ctx.limitedToUser(77L));
        org.junit.jupiter.api.Assertions.assertFalse(
                com.forge.modules.ai.agent.tools.ToolExecutionContext.of(0L).hasUser());
    }

    @Test
    void 原文变更或解绑后不再返回检查点片段() {
        var doc = doc(1L, "规则", "摘要中有证据", "正文");
        when(documentMapper.selectList(any())).thenReturn(List.of(doc));
        var result = search(Map.of("keyword", "证据"));
        assertTrue(tool.resolve(result, USER, 1, List.of()).isEmpty());
        doc.setSummary("内容已变更");
        assertTrue(tool.resolve(result, USER, 1, List.of(1L)).isEmpty());
        assertThrows(BusinessException.class, () -> tool.execute(Map.of("keyword", "证据"), USER));
        assertThrows(BusinessException.class, () -> tool.search(Map.of("keyword", "证据"), USER, 1, List.of()));
    }

    private DocumentSearchTool.SearchResult search(Map<String, Object> args) {
        return tool.search(args, USER, 1, List.of(1L, 2L, 3L));
    }

    private AiDocument doc(Long id, String fileName, String summary, String content) {
        AiDocument doc = new AiDocument();
        doc.setId(id);
        doc.setFileName(fileName);
        doc.setSummary(summary);
        doc.setContent(content);
        doc.setStatus(DocumentStatus.COMPLETED.getCode());
        return doc;
    }
}
