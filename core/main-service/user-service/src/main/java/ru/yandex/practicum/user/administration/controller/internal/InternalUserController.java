package ru.yandex.practicum.user.administration.controller.internal;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.*;
import ru.yandex.practicum.common.dto.UserDto;
import ru.yandex.practicum.user.administration.users.mapper.UserMapper;
import ru.yandex.practicum.user.administration.users.service.UserService;

import java.util.List;

@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalUserController {

    private final UserService userService;
    private final UserMapper mapper;

    @PostMapping("/batch")
    public List<UserDto> getByIds(@RequestBody List<Long> ids) {
        return ids.isEmpty() ? List.of() : userService.getUsers(ids, Pageable.unpaged());
    }

    @GetMapping("/{id}")
    public UserDto getUser(@PathVariable Long id) {
        return mapper.toDto(userService.getUserEntity(id));
    }

    @GetMapping("/{id}/exists")
    public boolean existsById(@PathVariable Long id) {
        return userService.existsById(id);
    }
}
