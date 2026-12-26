package camsquirrel.media;

import io.micronaut.context.annotation.ConfigurationProperties;

@ConfigurationProperties("camsquirrel.media")
public record MediaConfig(String binary, int apiPort, int webrtcPort, int webrtcUdpPort, int rtspPort) {
}
