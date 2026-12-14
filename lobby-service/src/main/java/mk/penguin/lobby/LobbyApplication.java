package mk.penguin.lobby;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@SpringBootApplication
@EnableScheduling
public class LobbyApplication {
    public static void main(String[] args) {
        SpringApplication.run(LobbyApplication.class, args);
    }

    @Configuration
    @EnableWebSocket
    static class WsConfig implements WebSocketConfigurer {
        private final LobbyHandler handler;
        private final GameProxy proxy;

        WsConfig(LobbyHandler handler, GameProxy proxy) {
            this.handler = handler;
            this.proxy = proxy;
        }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(handler, "/ws/lobby").setAllowedOriginPatterns("*");
            registry.addHandler(proxy, "/ws/game/*").setAllowedOriginPatterns("*");
        }
    }
}
