package ru.yandex.practicum.comments.service;

import feign.FeignException;
import feign.RetryableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.comments.entity.Comment;
import ru.yandex.practicum.comments.mapper.CommentMapper;
import ru.yandex.practicum.comments.repository.CommentRepository;
import ru.yandex.practicum.common.dto.*;
import ru.yandex.practicum.common.enums.EventState;
import ru.yandex.practicum.common.enums.SortType;
import ru.yandex.practicum.common.exception.ConflictException;
import ru.yandex.practicum.common.exception.ForbiddenException;
import ru.yandex.practicum.common.exception.NotFoundException;
import ru.yandex.practicum.common.openfeign.EventFeignClient;
import ru.yandex.practicum.common.openfeign.UserFeignClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class CommentServiceImpl implements CommentService {

    private final CommentRepository commentRepository;
    private final UserFeignClient userClient;
    private final EventFeignClient eventClient;
    private final CommentMapper commentMapper;

    @Override
    @Transactional
    public CommentDto createComment(Long userId, Long eventId, NewCommentDto dto) {
        UserDto author = getUserDtoOrThrow(userId);

        if (author == null) {
            throw new NotFoundException("Пользователь с id= " + userId + " не найден");
        }

        EventFullDto event = getEventOrThrow(eventId);

        if (event.getState() != EventState.PUBLISHED) {
            throw new ConflictException("Добавлять комментарии можно только к опубликованным событиям");
        }

        Comment comment = commentMapper.toEntity(dto, eventId, userId);

        Comment savedComment = commentRepository.save(comment);

        log.debug("Комментарий создан с id={}", savedComment.getId());
        CommentDto result = commentMapper.toDto(savedComment);
        result.setAuthor(new UserShortDto(userId, author.getName()));
        return result;
    }

    @Override
    @Transactional
    public CommentDto updateComment(Long userId, Long commentId, UpdateCommentDto dto) {
        if (!userClient.existsById(userId)) {
            throw new NotFoundException("Пользователь с id=" + userId + " не найден");
        }

        Comment comment = commentRepository.findById(commentId)
                .orElseThrow(() ->
                        new NotFoundException("Комментарий с id=" + commentId + " не найден")
                );

        if (!comment.getAuthorId().equals(userId)) {
            throw new ForbiddenException(
                    "Пользователь с id=" + userId
                            + " не является автором комментария с id="
                            + commentId
            );
        }

        if (comment.getDeleted()) {
            throw new ConflictException(
                    "Удалённый комментарий нельзя редактировать"
            );
        }

        commentMapper.update(dto, comment);
        comment.setUpdatedAt(LocalDateTime.now());

        Comment updatedComment = commentRepository.save(comment);

        return toDtoWithAuthor(updatedComment, loadAuthors(List.of(updatedComment)));
    }

    @Override
    @Transactional
    public void deleteCommentByUser(Long userId, Long commentId) {
        if (!userClient.existsById(userId)) {
            throw new NotFoundException(
                    "Пользователь с id=" + userId + " не найден"
            );
        }

        Comment comment = commentRepository.findById(commentId)
                .orElseThrow(() -> new NotFoundException(
                        "Комментарий с id=" + commentId + " не найден"
                ));

        if (!comment.getAuthorId().equals(userId)) {
            throw new ForbiddenException(
                    "Пользователь с id=" + userId
                            + " не является автором комментария с id="
                            + commentId
            );
        }

        if (!comment.getDeleted()) {
            comment.setDeleted(true);
            comment.setUpdatedAt(LocalDateTime.now());
            commentRepository.save(comment);
        }
    }

    @Override
    public List<CommentDto> getEventComments(Long eventId, int from, int size, String sort) {
        EventFullDto event = getEventOrThrow(eventId);

        if (event.getState() != EventState.PUBLISHED) {
            throw new NotFoundException(
                    "Опубликованное событие с id="
                            + eventId
                            + " не найдено"
            );
        }

        Pageable pageable;
        if (sort != null && sort.equalsIgnoreCase(SortType.VIEWS.name())) {
            pageable = PageRequest.of(from / size, size);
        } else {
            pageable = PageRequest.of(from / size, size, Sort.by("createdAt").ascending());
        }

        List<Comment> comments = commentRepository.findByEventIdAndDeletedFalse(eventId, pageable).getContent();
        List<CommentDto> result = commentMapper.toDtoList(comments);
        Map<Long, UserDto> authors = loadAuthors(comments);
        for (int index = 0; index < comments.size(); index++) {
            setAuthor(result.get(index), comments.get(index).getAuthorId(), authors);
        }
        return result;
    }

    @Override
    public CommentDto getComment(Long eventId, Long commentId) {
        Comment comment = commentRepository
                .findByIdAndDeletedFalse(commentId)
                .orElseThrow(() -> new NotFoundException(
                        "Комментарий с id=" + commentId + " не найден"
                ));

        EventFullDto event = getEventOrThrow(comment.getEventId());
        if (event.getState() != EventState.PUBLISHED) {
            throw new NotFoundException(
                    "Опубликованное событие с id="
                            + comment.getEventId()
                            + " не найдено"
            );
        }
        return toDtoWithAuthor(comment, loadAuthors(List.of(comment)));
    }

    @Override
    public List<CommentDto> getUserCommentsByAdmin(Long userId, int from, int size, String sort) {

        if (!userClient.existsById(userId)) {
            throw new NotFoundException(
                    "Пользователь с id=" + userId + " не найден"
            );
        }

        Pageable pageable;
        if (sort != null && sort.equalsIgnoreCase(SortType.VIEWS.name())) {
            pageable = PageRequest.of(from / size, size);
        } else {
            pageable = PageRequest.of(from / size, size, Sort.by("createdAt").ascending());
        }

        List<Comment> comments = commentRepository.findAllByAuthorId(userId, pageable).getContent();
        Map<Long, UserDto> authors = loadAuthors(comments);
        return comments.stream().map(comment -> toDtoWithAuthor(comment, authors)).toList();
    }

    @Override
    @Transactional
    public void deleteCommentByAdmin(Long commentId) {
        Comment comment = commentRepository.findById(commentId)
                .orElseThrow(() -> new NotFoundException(
                        "Комментарий с id=" + commentId + " не найден"
                ));

        commentRepository.delete(comment);
    }

    @Override
    public List<CommentDto> getEventCommentsByAdmin(Long eventId, int from, int size, String sort) {
        if (!eventClient.existsById(eventId)) {
            throw new NotFoundException(
                    "Событие с id=" + eventId + " не найдено"
            );
        }

        Pageable pageable;
        if (sort != null && sort.equalsIgnoreCase(SortType.VIEWS.name())) {
            pageable = PageRequest.of(from / size, size);
        } else {
            pageable = PageRequest.of(from / size, size, Sort.by("createdAt").ascending());
        }

        List<Comment> comments = commentRepository.findAllByEventId(eventId, pageable).getContent();
        Map<Long, UserDto> authors = loadAuthors(comments);
        return comments.stream().map(comment -> toDtoWithAuthor(comment, authors)).toList();
    }

    private CommentDto toDtoWithAuthor(Comment comment, Map<Long, UserDto> authors) {
        CommentDto result = commentMapper.toDto(comment);
        setAuthor(result, comment.getAuthorId(), authors);
        return result;
    }

    private void setAuthor(CommentDto dto, Long authorId, Map<Long, UserDto> authors) {
        UserDto author = authors.get(authorId);
        if (author != null) {
            dto.setAuthor(new UserShortDto(authorId, author.getName()));
        } else if (dto.getAuthor() == null) {
            dto.setAuthor(new UserShortDto(authorId, "Имя недоступно"));
        }
    }

    private Map<Long, UserDto> loadAuthors(List<Comment> comments) {
        List<Long> ids = comments.stream().map(Comment::getAuthorId).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return userClient.getByIds(ids).stream().collect(Collectors.toMap(UserDto::getId, Function.identity()));
        } catch (RetryableException | FeignException.FeignServerException exception) {
            log.warn("Could not load comment authors: {}", exception.getMessage());
            return Map.of();
        }
    }

    private EventFullDto getEventOrThrow(Long eventId) {
        EventFullDto event;
        try {
            event = eventClient.getEvent(eventId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Событие с id=" + eventId + " не найдено");
        }
        if (event == null) {
            throw new NotFoundException("Событие с id=" + eventId + " не найдено");
        }
        return event;
    }

    private UserDto getUserDtoOrThrow(Long userId) {
        try {
            return userClient.getEntity(userId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Пользователь с id=" + userId + " не найден");
        }
    }
}
