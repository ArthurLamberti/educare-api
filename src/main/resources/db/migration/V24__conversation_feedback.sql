-- Change 20: feedback on conversations, by the AI and by the teacher.

-- Summary kept on the conversation, so lists need no join: when the AI feedback was made and where the human
-- review stands. A pending request is only this state; the review row exists once the teacher has written it.
ALTER TABLE conversations
    ADD COLUMN feedback_at         TIMESTAMPTZ,
    ADD COLUMN review_status       VARCHAR(20) NOT NULL DEFAULT 'NONE'
        CONSTRAINT ck_conversations_review_status CHECK (review_status IN ('NONE', 'REQUESTED', 'REVIEWED')),
    ADD COLUMN review_requested_at TIMESTAMPTZ;

-- The teachers' pending reviews, oldest first.
CREATE INDEX ix_conversations_review_requested ON conversations (review_requested_at) WHERE review_status = 'REQUESTED';

-- At most one AI feedback per conversation (the key), generated once and kept. `content` is the feedback as JSON
-- (strengths, mistakes, vocabulary, tip, estimated level), written and read by the application.
CREATE TABLE conversation_feedback (
    conversation_id BIGINT       PRIMARY KEY REFERENCES conversations (id) ON DELETE CASCADE,
    tenant_id       BIGINT       NOT NULL REFERENCES tenants (id),
    content         TEXT         NOT NULL,
    model           VARCHAR(100) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL
);

-- The teacher's review: their comment and their verdict on the AI feedback (null when there was none).
CREATE TABLE conversation_reviews (
    conversation_id     BIGINT        PRIMARY KEY REFERENCES conversations (id) ON DELETE CASCADE,
    tenant_id           BIGINT        NOT NULL REFERENCES tenants (id),
    reviewer_id         BIGINT        NOT NULL REFERENCES users (id),
    comment             VARCHAR(4000) NOT NULL,
    ai_feedback_verdict VARCHAR(20)
        CONSTRAINT ck_conversation_reviews_verdict CHECK (ai_feedback_verdict IN ('CORRECT', 'HAS_ISSUES')),
    ai_feedback_notes   VARCHAR(2000),
    reviewed_at         TIMESTAMPTZ   NOT NULL,
    updated_at          TIMESTAMPTZ   NOT NULL
);
