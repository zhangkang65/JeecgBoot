package org.jeecg.modules.airag.llm.handler;

import org.jeecg.common.exception.JeecgBootBizTipException;
import org.jeecg.config.AiRagConfigBean;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.McpToolProviderWrapper;
import org.jeecg.modules.airag.llm.entity.AiragMcp;
import org.jeecg.modules.airag.llm.mapper.AiragMcpMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AIChatHandlerTest {

    @Test
    void shouldCloseConnectedMcpAndIdentifyFailedMcp() throws Exception {
        AiragMcp firstMcp = createMcp("first", "高德MCP", "https://mcp.amap.com/sse?key=valid");
        AiragMcp failedMcp = createMcp("second", "百度地图http", "https://mcp.map.baidu.com/mcp?ak=");

        AIChatHandler handler = spy(new AIChatHandler());
        handler.airagMcpMapper = mock(AiragMcpMapper.class);
        handler.aiRagConfigBean = mock(AiRagConfigBean.class);
        when(handler.airagMcpMapper.selectById("first")).thenReturn(firstMcp);
        when(handler.airagMcpMapper.selectById("second")).thenReturn(failedMcp);

        McpToolProviderWrapper connectedWrapper = mock(McpToolProviderWrapper.class);
        doReturn(connectedWrapper)
                .doThrow(new RuntimeException("Unexpected status code: 400"))
                .when(handler)
                .buildMcpToolProviderWrapper(anyString(), anyString(), anyString(), anyString(), nullable(String.class));

        AIChatParams params = new AIChatParams();
        params.setPluginIds(Arrays.asList("first", "second"));

        Method buildPlugins = AIChatHandler.class.getDeclaredMethod("buildPlugins", AIChatParams.class);
        buildPlugins.setAccessible(true);
        InvocationTargetException thrown = assertThrows(
                InvocationTargetException.class,
                () -> buildPlugins.invoke(handler, params)
        );

        JeecgBootBizTipException cause = assertInstanceOf(JeecgBootBizTipException.class, thrown.getCause());
        assertEquals("MCP服务[百度地图http]连接失败，请检查服务端点、鉴权信息和协议类型。", cause.getMessage());
        verify(connectedWrapper).close();
    }

    private static AiragMcp createMcp(String id, String name, String endpoint) {
        return new AiragMcp()
                .setId(id)
                .setName(name)
                .setCategory("mcp")
                .setType("http")
                .setEndpoint(endpoint)
                .setHeaders("{}");
    }
}
