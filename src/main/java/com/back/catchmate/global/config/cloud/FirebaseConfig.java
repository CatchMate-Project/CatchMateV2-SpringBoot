package com.back.catchmate.global.config.cloud;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

@Slf4j
@Configuration
public class FirebaseConfig {
    // 운영은 이미지에 키를 넣지 않고 서버에서 마운트한 파일 경로를 준다.
    @Value("${firebase.credentials:classpath:firebase-adminsdk.json}")
    private Resource credentials;

    @PostConstruct
    public void initialize() {
        try {
            if (!FirebaseApp.getApps().isEmpty()) {
                log.info("Firebase application is already initialized");
                return;
            }

            InputStream serviceAccount = credentials.getInputStream();

            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.fromStream(serviceAccount))
                    .build();

            FirebaseApp.initializeApp(options);
            log.info("Firebase initialized successfully");

            FirebaseApp firebaseApp = FirebaseApp.getInstance();
            log.info("Firebase Project ID = {}", firebaseApp.getOptions().getProjectId());

            log.info("Firebase App Name={}", firebaseApp.getName());

            log.info("ProjectId={}", firebaseApp.getOptions().getProjectId());

        } catch (IOException e) {
            log.error("Firebase init failed", e);
        }
    }
}
