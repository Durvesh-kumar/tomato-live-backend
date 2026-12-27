package com.tomatolive.modules.eval.service;

import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.eval.dto.EvalActorsRequest;
import com.tomatolive.modules.eval.dto.EvalActorsResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EvalService {

    private final AuthRepository userRepository;
    private final JwtUtils jwtUtils;

    @Transactional
    public EvalActorsResponse createActors(EvalActorsRequest req) {
        int capacity = req.getRiderCapacity() != null ? req.getRiderCapacity() : 2;
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        List<EvalActorsResponse.RiderActor> riders = new ArrayList<>();
        for (int i = 0; i < Math.max(0, req.getRiders()); i++) {
            User user = saveOrGetActiveUser("eval-rider-" + suffix + "-" + i + "@tomato.live", Role.RIDER);
            riders.add(EvalActorsResponse.RiderActor.builder()
                    .id(user.getId())
                    .token(jwtUtils.generateAccessToken(user))
                    .capacity(capacity)
                    .build());
        }

        List<EvalActorsResponse.SimpleActor> restaurants = new ArrayList<>();
        for (int i = 0; i < Math.max(0, req.getRestaurants()); i++) {
            User user = saveOrGetActiveUser("eval-rest-" + suffix + "-" + i + "@tomato.live", Role.RESTAURANT);
            restaurants.add(EvalActorsResponse.SimpleActor.builder()
                    .id(user.getId())
                    .token(jwtUtils.generateAccessToken(user))
                    .build());
        }

        List<EvalActorsResponse.SimpleActor> customers = new ArrayList<>();
        for (int i = 0; i < Math.max(0, req.getCustomers()); i++) {
            User user = saveOrGetActiveUser("eval-cust-" + suffix + "-" + i + "@tomato.live", Role.CUSTOMER);
            customers.add(EvalActorsResponse.SimpleActor.builder()
                    .id(user.getId())
                    .token(jwtUtils.generateAccessToken(user))
                    .build());
        }

        List<EvalActorsResponse.SimpleActor> admins = new ArrayList<>();
        for (int i = 0; i < Math.max(0, req.getCustomers()); i++) {
            User user = saveOrGetActiveUser("eval-admin-" + suffix + "-" + i + "@tomato.live", Role.ADMIN);
            admins.add(EvalActorsResponse.SimpleActor.builder()
                    .id(user.getId())
                    .token(jwtUtils.generateAccessToken(user))
                    .build());
        }

        List<EvalActorsResponse.SimpleActor> managers = new ArrayList<>();
        for (int i = 0; i < Math.max(0, req.getCustomers()); i++) {
            User user = saveOrGetActiveUser("eval-manager-" + suffix + "-" + i + "@tomato.live", Role.MANAGER);
            managers.add(EvalActorsResponse.SimpleActor.builder()
                    .id(user.getId())
                    .token(jwtUtils.generateAccessToken(user))
                    .build());
        }

        return EvalActorsResponse.builder()
                .riders(riders)
                .restaurants(restaurants)
                .customers(customers)
                .admins(admins)
                .managers(managers)
                .build();
    }

    private User saveOrGetActiveUser(String email, Role role) {
        return userRepository.findByEmail(email).orElseGet(() -> {
            User user = User.builder()
                    .name("Eval " + role.name())
                    .email(email)
                    .role(role)
                    .status(UserStatus.ACTIVE)
                    .tokenVersion(0)
                    .build();
            return userRepository.save(user);
        });
    }
}