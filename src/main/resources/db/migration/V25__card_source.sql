-- Change 21: where a card came from. AI cards are made from the vocabulary an AI feedback suggested; the source
-- is fixed at creation, so a teacher's edit never hides that the text came from the AI.
ALTER TABLE cards ADD COLUMN source VARCHAR(10) NOT NULL DEFAULT 'TEACHER'
    CONSTRAINT ck_cards_source CHECK (source IN ('TEACHER', 'AI'));
