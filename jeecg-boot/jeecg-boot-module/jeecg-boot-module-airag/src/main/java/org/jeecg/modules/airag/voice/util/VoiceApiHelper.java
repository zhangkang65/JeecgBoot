package org.jeecg.modules.airag.voice.util;

import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.config.AiChatConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;


/**
* @Description: <p>统一封装 语音 HTTP API 调用逻辑，供语音模块和视频模块复用</p>
* 
* @author: wangshuai
* @date: 2026/3/13 16:19
*/
@Slf4j
@Component
public class VoiceApiHelper {

    @Autowired
    private AiChatConfig aiChatConfig;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 调用 TTS API 生成语音文件（使用yml默认voice和speed）
     *
     * @param text      要转换的文本
     * @param audioPath 音频输出路径
     */
    public void generateAudio(String text, Path audioPath) throws IOException, InterruptedException {
        AiChatConfig.VoiceModelConfig config = aiChatConfig.getAiModelVoice();
        generateAudio(text, audioPath, config.getVoice(), config.getSpeed());
    }

    /**
     * 调用 TTS API 生成语音文件（自定义voice和speed）
     *
     * @param text      要转换的文本
     * @param audioPath 音频输出路径
     * @param voice     声色
     * @param speed     语速
     */
    public void generateAudio(String text, Path audioPath, String voice, double speed) throws IOException, InterruptedException {
        AiChatConfig.VoiceModelConfig config = aiChatConfig.getAiModelVoice();

        if ("QWEN".equalsIgnoreCase(config.getProvider())) {
            if (Double.compare(speed, 1.0D) != 0) {
                log.warn("Qwen-TTS当前接口不支持speed参数，requestedSpeed={}将按默认语速合成", speed);
            }
            generateQwenAudio(text, audioPath, voice, config);
            return;
        }

        generateOpenAiCompatibleAudio(text, audioPath, voice, speed, config);
    }

    /**
     * 调用阿里云百炼 Qwen-TTS 原生接口。该接口返回音频 URL，需要再下载音频文件。
     */
    private void generateQwenAudio(String text, Path audioPath, String voice,
                                   AiChatConfig.VoiceModelConfig config) throws IOException, InterruptedException {
        String apiHost = trimTrailingSlash(config.getApiHost());
        String url = apiHost + "/services/aigc/multimodal-generation/generation";

        JSONObject input = new JSONObject();
        input.put("text", text);
        input.put("voice", voice);

        JSONObject body = new JSONObject();
        body.put("model", config.getModel());
        body.put("input", input);

        log.info("Qwen TTS请求: url={}, model={}, voice={}, textLength={}",
                url, config.getModel(), voice, text.length());

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + config.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toJSONString()))
                .timeout(Duration.ofSeconds(config.getTimeout()))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.error("Qwen TTS API调用失败: status={}, body={}", response.statusCode(), response.body());
            throw new RuntimeException("Qwen TTS API调用失败，状态码: " + response.statusCode() + "，" + response.body());
        }

        JSONObject responseJson = JSONObject.parseObject(response.body());
        JSONObject output = responseJson.getJSONObject("output");
        JSONObject audio = output == null ? null : output.getJSONObject("audio");
        String audioUrl = audio == null ? null : audio.getString("url");
        if (audioUrl == null || audioUrl.isBlank()) {
            String message = responseJson.getString("message");
            throw new RuntimeException("Qwen TTS未返回音频地址" + (message == null ? "" : "：" + message));
        }

        HttpRequest audioRequest = HttpRequest.newBuilder()
                .uri(URI.create(audioUrl))
                .GET()
                .timeout(Duration.ofSeconds(config.getTimeout()))
                .build();
        HttpResponse<InputStream> audioResponse = httpClient.send(audioRequest, HttpResponse.BodyHandlers.ofInputStream());
        if (audioResponse.statusCode() != 200) {
            String errorBody;
            try (InputStream is = audioResponse.body()) {
                errorBody = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            throw new RuntimeException("Qwen TTS音频下载失败，状态码: " + audioResponse.statusCode() + "，" + errorBody);
        }

        try (InputStream is = audioResponse.body()) {
            Files.copy(is, audioPath, StandardCopyOption.REPLACE_EXISTING);
        }
        log.info("Qwen TTS语音已生成: {}", audioPath);
    }

    /**
     * 调用 OpenAI 兼容的 TTS 接口，供原有供应商使用。
     */
    private void generateOpenAiCompatibleAudio(String text, Path audioPath, String voice, double speed,
                                               AiChatConfig.VoiceModelConfig config) throws IOException, InterruptedException {
        String apiHost = config.getApiHost();
        String url = apiHost.endsWith("/") ? apiHost + "audio/speech" : apiHost + "/audio/speech";

        JSONObject body = new JSONObject();
        body.put("model", config.getModel());
        body.put("input", text);
        body.put("voice", voice);
        body.put("speed", speed);
        body.put("response_format", "wav");

        log.info("TTS请求: url={}, model={}, voice={}, speed={}, textLength={}", url, config.getModel(), voice, speed, text.length());

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + config.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toJSONString()))
                .timeout(Duration.ofSeconds(config.getTimeout()))
                .build();

        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            String errorBody = new String(response.body().readAllBytes());
            log.error("TTS API调用失败: status={}, body={}", response.statusCode(), errorBody);
            throw new RuntimeException("TTS API调用失败，状态码: " + response.statusCode() + "，" + errorBody);
        }

        try (InputStream is = response.body()) {
            Files.copy(is, audioPath, StandardCopyOption.REPLACE_EXISTING);
        }
        log.info("TTS语音已生成: {}", audioPath);
    }

    private String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("TTS apiHost不能为空");
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
