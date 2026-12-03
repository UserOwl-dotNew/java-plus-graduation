package ru.yandex.practicum.common.openfeign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import ru.yandex.practicum.common.dto.UserDto;

import java.util.List;

@FeignClient(name = "user-service")
public interface UserFeignClient {
    @PostMapping("/internal/users/batch")
    List<UserDto> getByIds(@RequestBody List<Long> ids);

    @GetMapping("/internal/users/{id}")
    UserDto getEntity(@PathVariable("id") Long id);

    @GetMapping("/internal/users/{id}/exists")
    boolean existsById(@PathVariable("id") Long id);
}
