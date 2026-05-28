package com.lepetitdumarche.exception;

/**
 * Levée quand la Conversation référencée par conversationId n'existe pas.
 */
public class ConversationNotFoundException extends RuntimeException {

    private final Long conversationId;

    public ConversationNotFoundException(Long conversationId) {
        super("Conversation introuvable : " + conversationId);
        this.conversationId = conversationId;
    }

    public Long getConversationId() {
        return conversationId;
    }
}
