package com.ambtransfer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
// 报价超时自动关闭需要定时任务（见 QuoteExpiryTask）
@EnableScheduling
public class AmbulanceTransferApplication {
    public static void main(String[] args) {
        SpringApplication.run(AmbulanceTransferApplication.class, args);
    }
}
