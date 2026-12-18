package vn.hcmute.edu.sia.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import vn.hcmute.edu.sia.entity.AIConversation;
import vn.hcmute.edu.sia.entity.ChatConversation;
import vn.hcmute.edu.sia.entity.DirectConversation;

public interface ChatConversationRepository extends MongoRepository<ChatConversation, String> {
    Optional<DirectConversation> findByStudentIdAndAdvisorIdAndConversationType(String studentId, String advisorId, String conversationType);
    List<DirectConversation> findByStudentIdAndConversationType(String studentId, String conversationType);
    List<DirectConversation> findByAdvisorIdAndConversationType(String advisorId, String conversationType);

    @Query(value = "{'student_id': ?0, 'conversation_type': 'AI', 'deleted_at': null}",
            sort = "{'last_message_at': -1, 'created_at': -1}")
    List<AIConversation> findAiHistoryByStudentId(String studentId);

    Optional<AIConversation> findByIdAndStudentIdAndConversationTypeAndDeletedAtIsNull(
            String id, String studentId, String conversationType);
}
