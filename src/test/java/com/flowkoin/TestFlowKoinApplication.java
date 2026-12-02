package com.flowkoin;

import org.springframework.boot.SpringApplication;

public class TestFlowKoinApplication {

    public static void main(String[] args) {
        SpringApplication.from(FlowKoinApplication::main).with(TestcontainersConfiguration.class).run(args);
    }

}
