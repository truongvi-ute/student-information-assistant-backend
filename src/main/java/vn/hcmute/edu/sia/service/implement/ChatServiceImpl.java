package vn.hcmute.edu.sia.service.implement;

import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.request.MarkChatReadRequest;
import vn.hcmute.edu.sia.dto.request.SendChatMessageRequest;
import vn.hcmute.edu.sia.dto.response.*;
import vn.hcmute.edu.sia.entity.AIConversation;
import vn.hcmute.edu.sia.entity.AIMessage;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.ChatConversation;
import vn.hcmute.edu.sia.entity.ChatMessage;
import vn.hcmute.edu.sia.entity.DirectConversation;
import vn.hcmute.edu.sia.entity.UserMessage;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.MessageSenderType;
import vn.hcmute.edu.sia.exception.RecallWindowExpiredException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.ChatConversationRepository;
import vn.hcmute.edu.sia.repository.ChatMessageRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.service.ChatService;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Slf4j
public class ChatServiceImpl implements ChatService {
    private static final String USER_QUEUE_MESSAGES = "/queue/messages";
    private static final String USER_QUEUE_READ_RECEIPTS = "/queue/read-receipts";
    private static final String USER_QUEUE_MESSAGE_CHANGES = "/queue/message-changes";
    private static final String USER_QUEUE_CONVERSATION_CLEARED = "/queue/conversation-cleared";

    private final AccountRepository accountRepository;
    private final AdvisorProfileRepository advisorProfileRepository;
    private final DepartmentRepository departmentRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final ChatConversationRepository conversationRepository;
    private final ChatMessageRepository messageRepository;
    private final MongoTemplate mongoTemplate;
    private final Clock clock;

    @Autowired
    public ChatServiceImpl(
            AccountRepository accountRepository,
            AdvisorProfileRepository advisorProfileRepository,
            DepartmentRepository departmentRepository,
            SimpMessagingTemplate messagingTemplate,
            ChatConversationRepository conversationRepository,
            ChatMessageRepository messageRepository,
            MongoTemplate mongoTemplate
    ) {
        this(
                accountRepository,
                advisorProfileRepository,
                departmentRepository,
                messagingTemplate,
                conversationRepository,
                messageRepository,
                mongoTemplate,
                Clock.systemUTC()
        );
    }

    public ChatServiceImpl(
            AccountRepository accountRepository,
            AdvisorProfileRepository advisorProfileRepository,
            DepartmentRepository departmentRepository,
            SimpMessagingTemplate messagingTemplate,
            ChatConversationRepository conversationRepository,
            ChatMessageRepository messageRepository,
            MongoTemplate mongoTemplate,
            Clock clock
    ) {
        this.accountRepository = accountRepository;
        this.advisorProfileRepository = advisorProfileRepository;
        this.departmentRepository = departmentRepository;
        this.messagingTemplate = messagingTemplate;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.mongoTemplate = mongoTemplate;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Override
    public void sendPrivateMessage(
            UUID senderId,
            SendChatMessageRequest request
    ) {
        if (request == null || request.recipientId() == null) {
            throw new IllegalArgumentException("Recipient ID must not be null");
        }

        Account sender = accountRepository.findById(senderId)
                .orElseThrow(() -> new IllegalArgumentException("Sender not found"));

        Account recipient = accountRepository.findById(request.recipientId())
                .orElseThrow(() -> new IllegalArgumentException("Recipient not found"));

        if (sender.getAccessStatus() == AccountAccessStatus.BLOCKED
                || recipient.getAccessStatus() == AccountAccessStatus.BLOCKED) {
            throw new IllegalArgumentException("Blocked accounts cannot send or receive chat messages");
        }

        boolean allowedPair = isAllowedDirectPair(sender.getRole(), recipient.getRole());

        if (!allowedPair) {
            throw new IllegalArgumentException(
                    "Chat is only allowed between advisor and student"
            );
        }

        String content = request.message() == null
                ? ""
                : request.message().trim();

        if (content.isBlank()) {
            throw new IllegalArgumentException("Message must not be blank");
        }

        String clientMessageId = UserMessage.normalizeClientMessageId(request.clientMessageId());

        Account student = sender.getRole() == AccountRole.STUDENT
                ? sender
                : recipient;

        Account advisor = sender.getRole() == AccountRole.ADVISOR
                ? sender
                : recipient;

        DirectConversation conversation = getOrCreateConversation(
                student,
                advisor
        );

        if (clientMessageId != null) {
            UserMessage existingMessage = findExistingUserMessage(
                    conversation.getId(),
                    sender.getId().toString(),
                    clientMessageId
            );
            if (existingMessage != null) {
                handleExistingDirectRetry(existingMessage, sender, recipient, true);
                return;
            }
        }

        if (sender.getRole() == AccountRole.STUDENT && !isConversationVisible(conversation, senderId)) {
            requireActiveDepartment(advisor);
        }

        UserMessage message = new UserMessage(
                conversation.getId(),
                sender.getId(),
                sender.getRole(),
                content,
                clientMessageId
        );

        UserMessage saved;
        try {
            saved = messageRepository.save(message);
        } catch (DuplicateKeyException exception) {
            if (clientMessageId != null) {
                UserMessage concurrentExisting = findExistingUserMessage(
                        conversation.getId(),
                        sender.getId().toString(),
                        clientMessageId
                );
                if (concurrentExisting != null) {
                    handleExistingDirectRetry(concurrentExisting, sender, recipient, false);
                    return;
                }
            }
            throw exception;
        }

        DirectConversation latest = updateConversationActivityTimestamp(saved);

        ChatMessageEvent event = toChatEvent(saved, sender.getId(), recipient.getId());

        sendVisibleMessage(latest, saved, recipient, event);
        sendVisibleMessage(latest, saved, sender, event);
    }

    @Override
    public List<ChatContactResponse> getContacts(UUID currentUserId) {
        Account currentUser = accountRepository.findById(currentUserId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));

        AccountRole contactRole = switch (currentUser.getRole()) {
            case ADVISOR -> AccountRole.STUDENT;
            case STUDENT -> AccountRole.ADVISOR;
            default -> throw new IllegalArgumentException(
                    "Only advisors and students can use chat"
            );
        };

        if (contactRole == AccountRole.ADVISOR) {
            return advisorProfileRepository
                    .findAllWithAccountAndDepartmentByAccountAccessStatus(
                            AccountRole.ADVISOR,
                            AccountAccessStatus.ACTIVE
                    )
                    .stream()
                    .map(profile -> new ChatContactResponse(
                            profile.getAccount().getId(),
                            profile.getAccount().getFullName(),
                            profile.getAccount().getRole(),
                            profile.getDepartment().getId(),
                            profile.getDepartment().getName()
                    ))
                    .toList();
        }

        return accountRepository.findAllByRole(contactRole)
                .stream()
                .map(account -> new ChatContactResponse(
                        account.getId(),
                        account.getFullName(),
                        account.getRole(),
                        null,
                        null
                ))
                .toList();
    }

    @Override
    public List<DepartmentResponse> getDepartments() {
        return departmentRepository.findAllByStatus(CatalogStatus.ACTIVE)
                .stream()
                .map(d -> new DepartmentResponse(d.getId(), d.getName()))
                .toList();
    }

    @Override
    public boolean hasVisibleConversation(UUID studentId, UUID advisorId) {
        return conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                        studentId.toString(), advisorId.toString(), "ADVISOR")
                .filter(conv -> conv.getDeletedAt() == null)
                .filter(conv -> isConversationVisible(conv, advisorId))
                .isPresent();
    }

    private boolean isConversationVisible(DirectConversation conv, UUID viewerId) {
        return conv.clearedAtFor(viewerId) == null
                || mongoTemplate.exists(new Query(visibleHistoryCriteria(conv, viewerId)), ChatMessage.class);
    }

    @Override
    public List<ChatConversationResponse> getConversations(UUID currentUserId) {
        Account currentUser = accountRepository.findById(currentUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account not found"));

        List<DirectConversation> rawConversations;
        if (currentUser.getRole() == AccountRole.STUDENT) {
            rawConversations = conversationRepository
                    .findByStudentIdAndConversationType(currentUserId.toString(), "ADVISOR");
        } else if (currentUser.getRole() == AccountRole.ADVISOR) {
            rawConversations = conversationRepository
                    .findByAdvisorIdAndConversationType(currentUserId.toString(), "ADVISOR");
        } else {
            return List.of();
        }

        List<DirectConversation> activeConversations = rawConversations.stream()
                .filter(c -> c.getDeletedAt() == null)
                .toList();

        if (activeConversations.isEmpty()) {
            return List.of();
        }

        Set<UUID> partnerIds = new HashSet<>();
        for (DirectConversation c : activeConversations) {
            String partnerIdStr = currentUser.getRole() == AccountRole.STUDENT
                    ? c.getAdvisorId()
                    : c.getStudentId();
            if (partnerIdStr == null) {
                continue;
            }
            try {
                partnerIds.add(UUID.fromString(partnerIdStr));
            } catch (IllegalArgumentException invalidId) {
                log.debug("Skipping a conversation with an invalid partner identifier");
            }
        }

        if (partnerIds.isEmpty()) {
            return List.of();
        }

        Map<UUID, Account> accountMap = accountRepository.findAllById(partnerIds).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));

        Map<UUID, AdvisorProfile> advisorMap = Collections.emptyMap();
        if (currentUser.getRole() == AccountRole.STUDENT) {
            advisorMap = advisorProfileRepository
                    .findAllWithAccountAndDepartmentByAccountIdIn(
                            partnerIds,
                            AccountRole.ADVISOR
                    ).stream()
                    .collect(Collectors.toMap(
                            profile -> profile.getAccount().getId(),
                            Function.identity()
                    ));
        }

        List<String> conversationIds = activeConversations.stream()
                .map(DirectConversation::getId)
                .toList();
        Map<String, Long> unreadCounts = computeUnreadCounts(activeConversations, currentUser.getRole());
        Map<String, Document> latestVisibleMessages = computeLatestVisibleMessages(conversationIds, currentUserId);

        List<ChatConversationResponse> result = new ArrayList<>();
        for (DirectConversation conv : activeConversations) {
            UUID partnerId;
            try {
                partnerId = currentUser.getRole() == AccountRole.STUDENT
                        ? UUID.fromString(conv.getAdvisorId())
                        : UUID.fromString(conv.getStudentId());
            } catch (Exception e) {
                continue;
            }

            Account partner = accountMap.get(partnerId);
            if (partner == null) {
                continue;
            }

            String departmentName = null;
            if (advisorMap.containsKey(partnerId)) {
                AdvisorProfile advisor = advisorMap.get(partnerId);
                if (advisor.getDepartment() != null) {
                    departmentName = advisor.getDepartment().getName();
                }
            }

            Document previewDoc = latestVisibleMessages.get(conv.getId());
            String lastMsg = previewDoc != null && previewDoc.getString("content") != null
                    ? previewDoc.getString("content")
                    : "";
            Instant lastMsgAt = previewDoc != null
                    ? extractInstant(previewDoc.get("createdAt"))
                    : null;
            if (conv.isClearedFor(currentUserId, lastMsgAt)) {
                continue;
            }
            if (lastMsgAt == null) {
                lastMsgAt = conv.getCreatedAt();
            }

            Instant partnerLastReadAt = currentUser.getRole() == AccountRole.STUDENT
                    ? conv.getAdvisorLastReadAt()
                    : conv.getStudentLastReadAt();
            long unreadCount = unreadCounts.getOrDefault(conv.getId(), 0L);

            result.add(new ChatConversationResponse(
                    conv.getId(),
                    partner.getId(),
                    partner.getFullName(),
                    partner.getRole(),
                    departmentName,
                    lastMsg,
                    lastMsgAt,
                    unreadCount,
                    partnerLastReadAt,
                    conv.clearedAtFor(currentUserId)
            ));
        }

        result.sort((a, b) -> {
            Instant t1 = a.lastMessageAt();
            Instant t2 = b.lastMessageAt();
            if (t1 == null && t2 == null) return 0;
            if (t1 == null) return 1;
            if (t2 == null) return -1;
            return t2.compareTo(t1);
        });

        return result;
    }

    @Override
    public ClearConversationResponse clearConversation(UUID actorId, String conversationId, Instant expectedClearedAt) {
        Account actor = requireActiveChatAccount(actorId);
        DirectConversation conv = requireActiveDirectConversationForMember(
                conversationId, actorId, "Conversation not found"
        );
        boolean isStudent = actorId.toString().equals(conv.getStudentId());
        String clearField = isStudent ? "student_cleared_at" : "advisor_cleared_at";
        Instant previous = conv.clearedAtFor(actorId);
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        String partnerId = resolvePartnerId(conv, actorId);

        if (expectedClearedAt != null && (previous == null || expectedClearedAt.isAfter(previous))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid conversation clear timestamp");
        }
        if (previous != null && (!previous.equals(expectedClearedAt) || !now.isAfter(previous))) {
            return new ClearConversationResponse(conv.getId(), partnerId, previous);
        }

        // Chỉ cập nhật khi mốc cũ còn khớp để lần gửi lại không ẩn thêm tin mới.
        Query query = new Query(Criteria.where("_id").is(conv.getId())
                .and("deleted_at").isNull()
                .and(isStudent ? "student_id" : "advisor_id").is(actorId.toString())
                .and(clearField).is(previous));
        var result = mongoTemplate.updateFirst(query, new Update().set(clearField, now), DirectConversation.class);
        if (result.getModifiedCount() == 0) {
            DirectConversation latest = requireActiveDirectConversationForMember(
                    conversationId, actorId, "Conversation not found"
            );
            return new ClearConversationResponse(conv.getId(), partnerId, latest.clearedAtFor(actorId));
        }

        ClearConversationResponse response = new ClearConversationResponse(conv.getId(), partnerId, now);
        sendEventToUser(actor.getEmail(), USER_QUEUE_CONVERSATION_CLEARED, response);
        return response;
    }

    @Override
    public MarkChatReadResponse markConversationAsRead(
            UUID currentUserId,
            MarkChatReadRequest request
    ) {
        if (request == null || request.contactId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Contact ID is required");
        }

        Account currentUser = accountRepository.findById(currentUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account not found"));

        Account contact = accountRepository.findById(request.contactId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Contact not found"));

        if (!isAllowedDirectPair(currentUser.getRole(), contact.getRole())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Chat is only allowed between advisor and student"
            );
        }

        UUID studentId = currentUser.getRole() == AccountRole.STUDENT
                ? currentUserId
                : request.contactId();
        UUID advisorId = currentUser.getRole() == AccountRole.ADVISOR
                ? currentUserId
                : request.contactId();

        var conversationOpt = conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(),
                advisorId.toString(),
                "ADVISOR"
        );

        if (conversationOpt.isEmpty() || conversationOpt.get().getDeletedAt() != null) {
            return new MarkChatReadResponse(null, request.contactId(), null, false);
        }

        DirectConversation conv = conversationOpt.get();
        Instant targetReadAt = resolveTargetReadAt(conv, request);
        if (targetReadAt == null || conv.isClearedFor(currentUserId, targetReadAt)) {
            return new MarkChatReadResponse(conv.getId(), request.contactId(), null, false);
        }

        boolean isStudent = currentUser.getRole() == AccountRole.STUDENT;
        String readField = isStudent ? "student_last_read_at" : "advisor_last_read_at";
        String clearField = isStudent ? "student_cleared_at" : "advisor_cleared_at";

        Query query = new Query(
                Criteria.where("_id").is(conv.getId())
                        .and("deleted_at").isNull()
                        .orOperator(Criteria.where(clearField).isNull(), Criteria.where(clearField).lt(targetReadAt))
        );
        Update update = new Update().max(readField, targetReadAt);
        DirectConversation beforeUpdate = mongoTemplate.findAndModify(
                query,
                update,
                FindAndModifyOptions.options().returnNew(false),
                DirectConversation.class
        );

        if (beforeUpdate == null) {
            return new MarkChatReadResponse(null, request.contactId(), null, false);
        }

        Instant beforeReadAt = isStudent
                ? beforeUpdate.getStudentLastReadAt()
                : beforeUpdate.getAdvisorLastReadAt();
        boolean updated = beforeReadAt == null || targetReadAt.isAfter(beforeReadAt);
        Instant effectiveReadAt = updated ? targetReadAt : beforeReadAt;

        if (updated) {
            ChatReadReceiptEvent receiptEvent = ChatReadReceiptEvent.of(
                    conv.getId(),
                    currentUser.getId().toString(),
                    contact.getId().toString(),
                    effectiveReadAt
            );
            sendEventToUser(contact.getEmail(), USER_QUEUE_READ_RECEIPTS, receiptEvent);
            sendEventToUser(currentUser.getEmail(), USER_QUEUE_READ_RECEIPTS, receiptEvent);
        }

        return new MarkChatReadResponse(conv.getId(), request.contactId(), effectiveReadAt, updated);
    }

    @Override
    public ChatHistoryResponse getHistory(
            UUID currentUserId,
            UUID contactId,
            int page,
            int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Page must be >= 0; size must be between 1 and 100"
            );
        }

        Account currentUser = accountRepository.findById(currentUserId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Account not found"
                ));

        Account contact = accountRepository.findById(contactId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Contact not found"
                ));

        boolean allowedPair = isAllowedDirectPair(currentUser.getRole(), contact.getRole());

        if (!allowedPair) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Chat is only allowed between advisor and student"
            );
        }

        UUID studentId = currentUser.getRole() == AccountRole.STUDENT
                ? currentUserId : contactId;

        UUID advisorId = currentUser.getRole() == AccountRole.ADVISOR
                ? currentUserId : contactId;

        var conversation = conversationRepository
                .findByStudentIdAndAdvisorIdAndConversationType(studentId.toString(), advisorId.toString(), "ADVISOR");

        if (conversation.isEmpty() || conversation.get().getDeletedAt() != null) {
            return new ChatHistoryResponse(null, List.of(), false, null, null, null);
        }

        DirectConversation conv = conversation.get();
        boolean isStudent = currentUser.getRole() == AccountRole.STUDENT;
        Instant myLastReadAt = isStudent ? conv.getStudentLastReadAt() : conv.getAdvisorLastReadAt();
        Instant partnerLastReadAt = isStudent ? conv.getAdvisorLastReadAt() : conv.getStudentLastReadAt();

        Criteria visibleCriteria = visibleHistoryCriteria(conv, currentUserId);
        Instant clearedAt = conv.clearedAtFor(currentUserId);
        Query historyQuery = new Query(visibleCriteria)
                .with(Sort.by(Sort.Order.desc("created_at"), Sort.Order.desc("_id")))
                .skip((long) page * size)
                .limit(size + 1);

        List<ChatMessage> rawFetched = mongoTemplate.find(historyQuery, ChatMessage.class);
        if (rawFetched == null) {
            rawFetched = List.of();
        }
        boolean hasNext = rawFetched.size() > size;
        List<ChatMessage> pageItems = hasNext ? rawFetched.subList(0, size) : rawFetched;

        List<ChatMessageResponse> messages = new ArrayList<>(
                pageItems.stream()
                        .filter(UserMessage.class::isInstance)
                        .map(UserMessage.class::cast)
                        .map(message -> toChatMessageResponse(message, conv.getId(), currentUserId, contactId))
                        .toList()
        );

        Collections.reverse(messages);

        return new ChatHistoryResponse(
                conv.getId(),
                messages,
                hasNext,
                partnerLastReadAt,
                myLastReadAt,
                clearedAt
        );
    }

    @Override
    public void hideMessageForMe(UUID actorId, String messageId) {
        if (messageId == null || messageId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message ID must not be blank");
        }

        Account actor = requireActiveChatAccount(actorId);
        ChatMessage rawMessage = messageRepository.findById(messageId.strip())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));

        if (!(rawMessage instanceof UserMessage userMessage)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }

        DirectConversation conv = requireActiveDirectConversationForMember(
                userMessage.getConversationId(),
                actorId,
                "Message not found"
        );

        if (!userMessage.isOwnedBy(actorId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You can only delete messages you sent"
            );
        }

        if (userMessage.isRecalled() || conv.isClearedFor(actorId, userMessage.getCreatedAt())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }

        if (userMessage.isHiddenForSender()) {
            return;
        }

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Query updateQuery = new Query(
                Criteria.where("_id").is(userMessage.getId())
                        .and("conversation_id").is(conv.getId())
                        .and("sender_user_id").is(actorId.toString())
                        .and("deleted_at").isNull()
                        .and("sender_hidden_at").isNull()
        );
        Update update = new Update()
                .set("sender_hidden_at", now)
                .set("updated_at", now);

        var result = mongoTemplate.updateFirst(updateQuery, update, UserMessage.class);
        if (result != null && result.getModifiedCount() > 0) {
            String partnerId = resolvePartnerId(conv, actorId);
            sendEventToUser(
                    actor.getEmail(),
                    USER_QUEUE_MESSAGE_CHANGES,
                    ChatMessageChangeEvent.hidden(
                            userMessage.getId(),
                            conv.getId(),
                            actorId.toString(),
                            partnerId,
                            now
                    )
            );
        }
    }

    @Override
    public void recallMessage(UUID actorId, String messageId) {
        Account actor = requireActiveChatAccount(actorId);
        if (messageId == null || messageId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }

        ChatMessage rawMessage = messageRepository.findById(messageId.strip())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
        if (!(rawMessage instanceof UserMessage userMessage)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }

        DirectConversation conv = requireActiveDirectConversationForMember(
                userMessage.getConversationId(),
                actorId,
                "Message not found"
        );

        if (!userMessage.isOwnedBy(actorId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You can only recall messages you sent"
            );
        }

        if (conv.isClearedFor(actorId, userMessage.getCreatedAt())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }
        if (userMessage.isRecalled()) {
            return;
        }

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        if (!userMessage.isWithinRecallWindow(now)) {
            throw new RecallWindowExpiredException();
        }

        Instant windowStart = now.minus(UserMessage.RECALL_WINDOW);
        Query updateQuery = new Query(
                Criteria.where("_id").is(userMessage.getId())
                        .and("conversation_id").is(conv.getId())
                        .and("sender_user_id").is(actorId.toString())
                        .and("deleted_at").isNull()
                        .and("created_at").gte(windowStart)
        );
        Update update = new Update()
                .set("deleted_at", now)
                .set("content", "")
                .unset("forwarded_context")
                .set("updated_at", now);

        var result = mongoTemplate.updateFirst(updateQuery, update, UserMessage.class);
        if (result == null || result.getModifiedCount() == 0) {
            ChatMessage latest = messageRepository.findById(userMessage.getId()).orElse(null);
            if (latest != null && latest.isDeleted()) {
                return;
            }
            throw new RecallWindowExpiredException();
        }

        String partnerId = resolvePartnerId(conv, actorId);
        ChatMessageChangeEvent event = ChatMessageChangeEvent.recalled(
                userMessage.getId(),
                conv.getId(),
                actorId.toString(),
                partnerId,
                now
        );
        sendEventToUser(actor.getEmail(), USER_QUEUE_MESSAGE_CHANGES, event);
        accountRepository.findById(UUID.fromString(partnerId))
                .ifPresent(partner -> sendEventToUser(partner.getEmail(), USER_QUEUE_MESSAGE_CHANGES, event));
    }

    private static String resolvePartnerId(DirectConversation conv, UUID actorId) {
        return conv.getStudentId().equals(actorId.toString())
                ? conv.getAdvisorId()
                : conv.getStudentId();
    }

    @Override
    public ForwardChatMessageResult forwardAiMessage(UUID studentId, ForwardAiMessageRequest request) {
        Account student = requireActiveChatAccount(studentId);
        if (student.getRole() != AccountRole.STUDENT) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only students can forward AI messages");
        }
        if (request == null || request.advisorId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Advisor ID is required");
        }
        if (request.sourceAiMessageId() == null || request.sourceAiMessageId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source AI message ID is required");
        }

        String normalizedClientId;
        try {
            normalizedClientId = UserMessage.normalizeClientMessageId(request.clientMessageId());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        if (normalizedClientId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Client message ID is required");
        }

        String note = request.note() != null ? request.note().strip() : null;
        if (note != null && !note.isEmpty()
                && note.codePointCount(0, note.length()) > UserMessage.MAX_FORWARD_NOTE_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Note must not exceed " + UserMessage.MAX_FORWARD_NOTE_LENGTH + " characters"
            );
        }

        Account advisor = accountRepository.findById(request.advisorId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Advisor not found"));
        if (advisor.getRole() != AccountRole.ADVISOR) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Recipient must be an advisor");
        }
        if (advisor.getAccessStatus() == AccountAccessStatus.BLOCKED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Advisor account is blocked");
        }

        String sourceAiMessageId = request.sourceAiMessageId().strip();
        Optional<DirectConversation> existingConvOpt = conversationRepository
                .findByStudentIdAndAdvisorIdAndConversationType(
                        studentId.toString(),
                        advisor.getId().toString(),
                        "ADVISOR"
                );
        if (existingConvOpt.isPresent()) {
            UserMessage existing = findExistingUserMessage(
                    existingConvOpt.get().getId(),
                    studentId.toString(),
                    normalizedClientId
            );
            if (existing != null) {
                return replayOrRejectForward(
                        existing,
                        sourceAiMessageId,
                        student,
                        advisor
                );
            }
            requireActiveDepartment(advisor);
        }

        ChatMessage rawAiMessage = messageRepository.findById(sourceAiMessageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source AI message not found"));
        if (!(rawAiMessage instanceof AIMessage aiMessage) || aiMessage.isDeleted()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Source AI message not found");
        }

        ChatConversation rawAiConv = conversationRepository.findById(aiMessage.getConversationId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source AI conversation not found"));
        if (!(rawAiConv instanceof AIConversation aiConv)
                || aiConv.getDeletedAt() != null
                || !studentId.toString().equals(aiConv.getStudentId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Source AI conversation not found");
        }

        String questionId = aiMessage.getReplyToMessageId();
        if (questionId == null || questionId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This AI answer has no linked question and cannot be forwarded"
            );
        }

        ChatMessage rawQuestion = messageRepository.findById(questionId.strip()).orElse(null);
        if (!(rawQuestion instanceof UserMessage questionMsg)
                || questionMsg.isDeleted()
                || !aiConv.getId().equals(questionMsg.getConversationId())
                || !questionMsg.isOwnedBy(studentId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Source question for this AI answer is no longer available"
            );
        }

        DirectConversation conv = existingConvOpt
                .orElseGet(() -> getOrCreateConversation(student, advisor));

        UserMessage forwarded = UserMessage.forwardedAi(
                conv.getId(),
                studentId,
                note,
                aiConv.getId(),
                questionMsg.getId(),
                aiMessage.getId(),
                questionMsg.getContent(),
                aiMessage.getContent(),
                normalizedClientId
        );

        UserMessage saved;
        try {
            saved = messageRepository.insert(forwarded);
        } catch (DuplicateKeyException ex) {
            UserMessage racedExisting = findExistingUserMessage(
                    conv.getId(),
                    studentId.toString(),
                    normalizedClientId
            );
            if (racedExisting == null) {
                throw ex;
            }
            return replayOrRejectForward(racedExisting, sourceAiMessageId, student, advisor);
        }

        DirectConversation latest = updateConversationActivityTimestamp(saved);
        ChatMessageEvent event = toChatEvent(saved, studentId, advisor.getId());
        sendVisibleMessage(latest, saved, advisor, event);
        boolean visibleToSender = sendVisibleMessage(latest, saved, student, event);

        return ForwardChatMessageResult.created(
                visibleToSender ? toChatMessageResponse(saved, conv.getId(), studentId, advisor.getId()) : null
        );
    }

    private ForwardChatMessageResult replayOrRejectForward(
            UserMessage existing,
            String requestedSourceAiMessageId,
            Account student,
            Account advisor
    ) {
        if (existing.isRecalled()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Forwarded message has already been recalled"
            );
        }
        if (!UserMessage.MESSAGE_TYPE_FORWARDED_AI.equals(existing.getMessageType())
                || !requestedSourceAiMessageId.equals(existing.getSourceAiMessageId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Client message ID conflicts with another message"
            );
        }
        if (existing.isHiddenForSender() || !handleExistingDirectRetry(existing, student, advisor, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Forwarded message is hidden for the sender");
        }
        return ForwardChatMessageResult.replayed(
                toChatMessageResponse(existing, existing.getConversationId(), student.getId(), advisor.getId())
        );
    }

    private Instant resolveTargetReadAt(DirectConversation conv, MarkChatReadRequest request) {
        if (request.lastMessageId() != null && !request.lastMessageId().isBlank()) {
            ChatMessage targetMsg = messageRepository.findById(request.lastMessageId().strip())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message not found"));
            if (!conv.getId().equals(targetMsg.getConversationId()) || targetMsg.getDeletedAt() != null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Message does not belong to this conversation"
                );
            }
            return targetMsg.getCreatedAt() != null
                    ? targetMsg.getCreatedAt().truncatedTo(ChronoUnit.MILLIS)
                    : null;
        }

        if (request.lastReadAt() != null) {
            if (conv.getLastMessageAt() == null) {
                return null;
            }
            Instant truncatedRequest = request.lastReadAt().truncatedTo(ChronoUnit.MILLIS);
            Instant truncatedLast = conv.getLastMessageAt().truncatedTo(ChronoUnit.MILLIS);
            return truncatedRequest.isAfter(truncatedLast) ? truncatedLast : truncatedRequest;
        }

        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Either lastMessageId or lastReadAt is required"
        );
    }

    private Map<String, Long> computeUnreadCounts(
            List<DirectConversation> conversations,
            AccountRole currentUserRole
    ) {
        MessageSenderType partnerSenderType = currentUserRole == AccountRole.STUDENT
                ? MessageSenderType.ADVISOR
                : MessageSenderType.STUDENT;

        List<Criteria> conversationCriteriaList = new ArrayList<>();
        for (DirectConversation conv : conversations) {
            Instant unreadAfter = currentUserRole == AccountRole.STUDENT
                    ? conv.getStudentLastReadAt()
                    : conv.getAdvisorLastReadAt();
            Instant clearedAt = currentUserRole == AccountRole.STUDENT
                    ? conv.getStudentClearedAt()
                    : conv.getAdvisorClearedAt();
            if (clearedAt != null && (unreadAfter == null || clearedAt.isAfter(unreadAfter))) {
                unreadAfter = clearedAt;
            }

            if (unreadAfter == null) {
                conversationCriteriaList.add(Criteria.where("conversation_id").is(conv.getId()));
            } else {
                conversationCriteriaList.add(
                        Criteria.where("conversation_id").is(conv.getId())
                                .and("created_at").gt(unreadAfter)
                );
            }
        }

        if (conversationCriteriaList.isEmpty()) {
            return Collections.emptyMap();
        }

        Criteria matchCriteria = new Criteria().andOperator(
                Criteria.where("deleted_at").isNull(),
                Criteria.where("sender_type").is(partnerSenderType.name()),
                new Criteria().orOperator(conversationCriteriaList.toArray(Criteria[]::new))
        );

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(matchCriteria),
                Aggregation.group("conversation_id").count().as("unreadCount")
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, "messages", Document.class);
        if (results == null) {
            return Collections.emptyMap();
        }

        Map<String, Long> unreadMap = new HashMap<>();
        for (Document doc : results.getMappedResults()) {
            Object idObj = doc.get("_id");
            Object countObj = doc.get("unreadCount");
            if (idObj != null && countObj instanceof Number number) {
                unreadMap.put(idObj.toString(), number.longValue());
            }
        }
        return unreadMap;
    }

    private DirectConversation updateConversationActivityTimestamp(UserMessage message) {
        Query query = new Query(Criteria.where("_id").is(message.getConversationId()).and("deleted_at").isNull());
        Update update = new Update()
                .unset("last_message")
                .max("last_message_at", message.getCreatedAt())
                .max("updated_at", message.getCreatedAt());
        // Lấy mốc xóa và thời điểm tin cuối ngay trước lần cập nhật này.
        DirectConversation before = mongoTemplate.findAndModify(query, update, DirectConversation.class);
        if (before == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
        return before;
    }

    private boolean sendVisibleMessage(DirectConversation conv, UserMessage message, Account viewer, ChatMessageEvent event) {
        if (conv.isClearedFor(viewer.getId(), message.getCreatedAt())) {
            return false;
        }
        sendEventToUser(viewer.getEmail(), USER_QUEUE_MESSAGES, event);
        return true;
    }

    private boolean handleExistingDirectRetry(
            UserMessage existingMessage,
            Account sender,
            Account recipient,
            boolean notifyRecipientIfRepaired
    ) {
        if (existingMessage.isRecalled()) {
            sendEventToUser(
                    sender.getEmail(),
                    USER_QUEUE_MESSAGE_CHANGES,
                    ChatMessageChangeEvent.recalled(
                            existingMessage.getId(),
                            existingMessage.getConversationId(),
                            sender.getId().toString(),
                            recipient.getId().toString(),
                            existingMessage.getDeletedAt()
                    )
            );
            return false;
        }

        DirectConversation conv = updateConversationActivityTimestamp(existingMessage);
        Instant createdAt = existingMessage.getCreatedAt();
        ChatMessageEvent event = toChatEvent(existingMessage, sender.getId(), recipient.getId());
        if (notifyRecipientIfRepaired
                && createdAt != null
                && (conv.getLastMessageAt() == null || createdAt.isAfter(conv.getLastMessageAt()))
                && !createdAt.isAfter(Instant.now(clock).minusSeconds(1))) {
            sendVisibleMessage(conv, existingMessage, recipient, event);
        }
        return !existingMessage.isHiddenForSender() && sendVisibleMessage(conv, existingMessage, sender, event);
    }

    private Map<String, Document> computeLatestVisibleMessages(
            List<String> conversationIds,
            UUID currentUserId
    ) {
        if (conversationIds.isEmpty()) {
            return Collections.emptyMap();
        }

        Criteria matchCriteria = new Criteria().andOperator(
                Criteria.where("conversation_id").in(conversationIds),
                visibleForUserCriteria(currentUserId)
        );

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(matchCriteria),
                Aggregation.sort(Sort.Direction.DESC, "created_at", "_id"),
                Aggregation.group("conversation_id")
                        .first("content").as("content")
                        .first("created_at").as("createdAt")
                        .first("message_type").as("messageType")
        );

        AggregationResults<Document> results =
                mongoTemplate.aggregate(aggregation, "messages", Document.class);
        if (results == null) {
            return Collections.emptyMap();
        }

        Map<String, Document> previewMap = new HashMap<>();
        for (Document doc : results.getMappedResults()) {
            Object idObj = doc.get("_id");
            if (idObj != null) {
                previewMap.put(idObj.toString(), doc);
            }
        }
        return previewMap;
    }

    private static Criteria visibleHistoryCriteria(DirectConversation conv, UUID currentUserId) {
        Criteria visibleCriteria = visibleForUserCriteria(currentUserId)
                .and("conversation_id").is(conv.getId());
        Instant clearedAt = conv.clearedAtFor(currentUserId);
        if (clearedAt != null) {
            visibleCriteria.and("created_at").gt(clearedAt);
        }
        return visibleCriteria;
    }

    private static Criteria visibleForUserCriteria(UUID viewerId) {
        return new Criteria().andOperator(
                Criteria.where("deleted_at").isNull(),
                new Criteria().orOperator(
                        Criteria.where("sender_hidden_at").isNull(),
                        Criteria.where("sender_user_id").ne(viewerId.toString())
                )
        );
    }

    private Account requireActiveChatAccount(UUID accountId) {
        if (accountId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account not found"));
        if (account.getAccessStatus() == AccountAccessStatus.BLOCKED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account is blocked");
        }
        if (account.getRole() != AccountRole.STUDENT && account.getRole() != AccountRole.ADVISOR) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only advisors and students can use chat");
        }
        return account;
    }

    private DirectConversation requireActiveDirectConversationForMember(
            String conversationId, UUID memberId, String notFoundReason
    ) {
        ChatConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, notFoundReason));
        if (!(conv instanceof DirectConversation directConv)
                || !"ADVISOR".equals(directConv.getConversationType())
                || directConv.getDeletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, notFoundReason);
        }
        String memberStr = memberId.toString();
        if (!memberStr.equals(directConv.getStudentId()) && !memberStr.equals(directConv.getAdvisorId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, notFoundReason);
        }
        return directConv;
    }

    private static Instant extractInstant(Object raw) {
        if (raw instanceof Instant instant) {
            return instant;
        }
        if (raw instanceof Date date) {
            return date.toInstant();
        }
        return null;
    }

    private ChatMessageResponse toChatMessageResponse(
            UserMessage message,
            String conversationId,
            UUID currentUserId,
            UUID contactId
    ) {
        String senderId = message.getSenderUserId();
        String recipientId = senderId.equals(currentUserId.toString())
                ? contactId.toString()
                : currentUserId.toString();

        return new ChatMessageResponse(
                message.getId(),
                conversationId,
                message.getClientMessageId(),
                senderId,
                recipientId,
                message.getContent(),
                message.getMessageType(),
                ForwardedAiContextResponse.from(message),
                message.getCreatedAt()
        );
    }

    private UserMessage findExistingUserMessage(
            String conversationId,
            String senderUserId,
            String clientMessageId
    ) {
        Query query = new Query(
                Criteria.where("conversation_id").is(conversationId)
                        .and("sender_user_id").is(senderUserId)
                        .and("client_message_id").is(clientMessageId)
        );
        return mongoTemplate.findOne(query, UserMessage.class);
    }

    private ChatMessageEvent toChatEvent(UserMessage saved, UUID senderId, UUID recipientId) {
        return ChatMessageEvent.chat(
                saved.getId(),
                saved.getConversationId(),
                saved.getClientMessageId(),
                senderId.toString(),
                recipientId.toString(),
                saved.getContent(),
                saved.getMessageType(),
                ForwardedAiContextResponse.from(saved),
                saved.getCreatedAt()
        );
    }

    private void sendEventToUser(String userEmail, String destination, Object payload) {
        if (userEmail == null || userEmail.isBlank()) {
            return;
        }
        messagingTemplate.convertAndSendToUser(userEmail, destination, payload);
    }

    private static boolean isAllowedDirectPair(AccountRole role1, AccountRole role2) {
        return (role1 == AccountRole.ADVISOR && role2 == AccountRole.STUDENT)
                || (role1 == AccountRole.STUDENT && role2 == AccountRole.ADVISOR);
    }

    private void requireActiveDepartment(Account advisor) {
        if (!advisorProfileRepository.existsByAccount_IdAndDepartment_Status(advisor.getId(), CatalogStatus.ACTIVE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Advisor department is no longer active.");
        }
    }

    private DirectConversation getOrCreateConversation(
            Account student,
            Account advisor
    ) {
        String studentId = student.getId().toString();
        String advisorId = advisor.getId().toString();

        var existing = conversationRepository
                .findByStudentIdAndAdvisorIdAndConversationType(
                        studentId,
                        advisorId,
                        "ADVISOR"
                );

        if (existing.isPresent()) {
            return existing.get();
        }

        requireActiveDepartment(advisor);
        try {
            return conversationRepository.insert(
                    new DirectConversation(
                            student.getId(),
                            advisor.getId()
                    )
            );
        } catch (DuplicateKeyException exception) {
            return conversationRepository
                    .findByStudentIdAndAdvisorIdAndConversationType(
                            studentId,
                            advisorId,
                            "ADVISOR"
                    )
                    .orElseThrow(() -> exception);
        }
    }
}
