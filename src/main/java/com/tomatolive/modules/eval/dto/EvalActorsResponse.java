package com.tomatolive.modules.eval.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalActorsResponse {

    private List<RiderActor> riders;
    private List<SimpleActor> restaurants;
    private List<SimpleActor> customers;
    private List<SimpleActor> admins;
    private List<SimpleActor> managers;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RiderActor {
        private UUID id;
        private String token;
        private int capacity;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SimpleActor {
        private UUID id;
        private String token;
    }
}