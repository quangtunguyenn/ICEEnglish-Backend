-- Schema đầy đủ cho database MỚI, TRỐNG (tương đương migration V1-V20). Không chạy trên database đã có dữ liệu.
--
-- PostgreSQL database dump
--


-- Dumped from database version 18.6
-- Dumped by pg_dump version 18.6

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: consultation_requests; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.consultation_requests (
    id uuid NOT NULL,
    student_fullname character varying(150) NOT NULL,
    bod integer NOT NULL,
    target_grade numeric NOT NULL,
    phone_number_request character varying(30) NOT NULL,
    date_request timestamp without time zone NOT NULL,
    status character varying(8) NOT NULL,
    CONSTRAINT consultation_requests_bod_check CHECK ((bod >= 1)),
    CONSTRAINT consultation_requests_status_check CHECK (((status)::text = ANY ((ARRAY['NOT_DONE'::character varying, 'DONE'::character varying])::text[]))),
    CONSTRAINT consultation_requests_target_grade_check CHECK (((target_grade >= (0)::numeric) AND (target_grade <= (10)::numeric)))
);


--
-- Name: exam_parts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.exam_parts (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    fixed_position boolean NOT NULL,
    order_index integer NOT NULL,
    part_name character varying(255) NOT NULL,
    part_type character varying(50) NOT NULL,
    passage_text text,
    recommended_time_seconds integer,
    shuffle_group character varying(255),
    translate text,
    exam_id uuid NOT NULL,
    CONSTRAINT exam_parts_part_type_check CHECK (((part_type)::text = ANY ((ARRAY['GRAMMAR'::character varying, 'CLOZE_TEST'::character varying, 'ARRANGEMENT'::character varying, 'READING_8'::character varying, 'READING_10'::character varying, 'FILLIN_CLOZE'::character varying])::text[])))
);


--
-- Name: exams; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.exams (
    id uuid NOT NULL,
    is_answers_revealed boolean NOT NULL,
    answers_url character varying(1000),
    created_at timestamp(6) without time zone NOT NULL,
    created_by character varying(100),
    duration_minutes integer,
    exam_type character varying(20) NOT NULL,
    guest_accessible boolean DEFAULT false NOT NULL,
    shuffle_parts boolean NOT NULL,
    status character varying(20) NOT NULL,
    title character varying(255) NOT NULL,
    video_id uuid,
    CONSTRAINT exams_exam_type_check CHECK (((exam_type)::text = ANY ((ARRAY['GENERAL_EXAM'::character varying, 'MOCK'::character varying, 'HOMEWORK'::character varying])::text[]))),
    CONSTRAINT exams_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'ARCHIVED'::character varying])::text[])))
);


--
-- Name: favorite_vocabularies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.favorite_vocabularies (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    word character varying(100) NOT NULL,
    meaning text NOT NULL
);


--
-- Name: guest_attempts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.guest_attempts (
    id uuid NOT NULL,
    exam_id uuid NOT NULL,
    mode character varying(20) NOT NULL,
    started_at timestamp without time zone NOT NULL,
    submitted_at timestamp without time zone,
    total_questions integer NOT NULL,
    total_correct integer,
    part_order jsonb NOT NULL,
    part_seconds jsonb NOT NULL,
    recommended_times jsonb NOT NULL,
    active_part_id uuid,
    active_part_started_at timestamp without time zone,
    answers jsonb
);


--
-- Name: part_time_logs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.part_time_logs (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    recommended_time_seconds integer,
    time_spent_seconds integer,
    part_id uuid NOT NULL,
    submission_id uuid NOT NULL
);


--
-- Name: question_related_videos; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.question_related_videos (
    question_id uuid NOT NULL,
    video_id uuid NOT NULL,
    order_index integer NOT NULL,
    CONSTRAINT question_related_videos_order_index_check CHECK ((order_index >= 0))
);


--
-- Name: questions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.questions (
    id uuid NOT NULL,
    content text NOT NULL,
    correct_opt character(1) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    explanation text,
    opt_a text NOT NULL,
    opt_b text NOT NULL,
    opt_c text NOT NULL,
    opt_d text NOT NULL,
    order_index integer NOT NULL,
    exam_id uuid,
    part_id uuid
);


--
-- Name: reading_answers; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reading_answers (
    id uuid NOT NULL,
    question_id uuid NOT NULL,
    option_key character(1) NOT NULL,
    content text NOT NULL,
    is_correct boolean NOT NULL,
    explanation text,
    CONSTRAINT reading_answers_option_key_check CHECK ((option_key = ANY (ARRAY['A'::bpchar, 'B'::bpchar, 'C'::bpchar, 'D'::bpchar])))
);


--
-- Name: reading_blogs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reading_blogs (
    id uuid NOT NULL,
    topic_id uuid NOT NULL,
    title character varying(250) NOT NULL,
    summary text NOT NULL,
    content_type character varying(20) NOT NULL,
    difficulty character varying(10) NOT NULL,
    estimated_reading_minutes integer,
    passage_blocks jsonb NOT NULL,
    cover_image_url character varying(1000),
    source_name character varying(250),
    source_url character varying(1000),
    guest_accessible boolean DEFAULT false NOT NULL,
    status character varying(12) DEFAULT 'DRAFT'::character varying NOT NULL,
    revision integer DEFAULT 1 NOT NULL,
    created_by character varying(100) NOT NULL,
    published_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT reading_blogs_content_type_check CHECK (((content_type)::text = ANY ((ARRAY['ARTICLE'::character varying, 'MAGAZINE'::character varying, 'STORY'::character varying, 'PASSAGE'::character varying])::text[]))),
    CONSTRAINT reading_blogs_difficulty_check CHECK (((difficulty)::text = ANY ((ARRAY['EASY'::character varying, 'MEDIUM'::character varying, 'HARD'::character varying])::text[]))),
    CONSTRAINT reading_blogs_estimated_reading_minutes_check CHECK ((estimated_reading_minutes > 0)),
    CONSTRAINT reading_blogs_revision_check CHECK ((revision > 0)),
    CONSTRAINT reading_blogs_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'ARCHIVED'::character varying])::text[])))
);


--
-- Name: reading_questions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reading_questions (
    id uuid NOT NULL,
    blog_id uuid NOT NULL,
    order_index integer NOT NULL,
    content text NOT NULL,
    skill_type character varying(32) NOT NULL,
    evidence_block_ids jsonb NOT NULL,
    explanation text NOT NULL,
    CONSTRAINT reading_questions_order_index_check CHECK ((order_index > 0)),
    CONSTRAINT reading_questions_skill_type_check CHECK (((skill_type)::text = ANY ((ARRAY['SKIMMING'::character varying, 'SCANNING'::character varying, 'INFERENCE'::character varying, 'VOCABULARY_IN_CONTEXT'::character varying, 'REFERENCE'::character varying])::text[])))
);


--
-- Name: reading_topics; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reading_topics (
    id uuid NOT NULL,
    slug character varying(80) NOT NULL,
    name character varying(150) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: reading_vocabularies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reading_vocabularies (
    id uuid NOT NULL,
    blog_id uuid NOT NULL,
    order_index integer NOT NULL,
    word character varying(150) NOT NULL,
    phonetic character varying(250),
    meaning text NOT NULL,
    example_sentence text,
    example_translation text,
    passage_block_id character varying(80),
    CONSTRAINT reading_vocabularies_order_index_check CHECK ((order_index > 0))
);


--
-- Name: sub_details; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sub_details (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    is_correct boolean NOT NULL,
    selected_opt character varying(1),
    question_id uuid NOT NULL,
    submission_id uuid NOT NULL
);


--
-- Name: submissions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.submissions (
    id uuid NOT NULL,
    active_part_started_at timestamp(6) without time zone,
    created_at timestamp(6) without time zone NOT NULL,
    mode character varying(20) NOT NULL,
    part_order jsonb,
    started_at timestamp(6) without time zone NOT NULL,
    submitted_at timestamp(6) without time zone,
    time_limit_minutes integer,
    total_correct integer,
    total_questions integer NOT NULL,
    active_part_id uuid,
    exam_id uuid NOT NULL,
    user_id uuid NOT NULL
);


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.users (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    dob date,
    full_name character varying(150),
    gender character varying(20),
    is_active boolean DEFAULT true NOT NULL,
    password_hash character varying(255) NOT NULL,
    password_mock character varying(100),
    role character varying(20) NOT NULL,
    student_irn character varying(50),
    username character varying(100) NOT NULL
);


--
-- Name: videos; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.videos (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    document_url character varying(500),
    guest_accessible boolean DEFAULT false NOT NULL,
    "position" character varying(32),
    position_chapter integer,
    position_lesson integer,
    title character varying(255) NOT NULL,
    video_type character varying(20) DEFAULT 'LECTURE'::character varying NOT NULL,
    video_url character varying(500) NOT NULL,
    CONSTRAINT ck_videos_position_format CHECK ((("position" IS NULL) OR (("position")::text ~ '^[0-9]+([.][0-9]+)?$'::text))),
    CONSTRAINT videos_video_type_check CHECK (((video_type)::text = ANY ((ARRAY['LECTURE'::character varying, 'PRACTICE'::character varying, 'EXAM_TIPS'::character varying])::text[])))
);


--
-- Name: vocabularies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.vocabularies (
    id uuid NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    example_sentence text,
    example_sentence_translate text,
    meaning text NOT NULL,
    phonetic character varying(250),
    word character varying(100) NOT NULL,
    video_id uuid NOT NULL
);


--
-- Name: consultation_requests consultation_requests_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.consultation_requests
    ADD CONSTRAINT consultation_requests_pkey PRIMARY KEY (id);


--
-- Name: exam_parts exam_parts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.exam_parts
    ADD CONSTRAINT exam_parts_pkey PRIMARY KEY (id);


--
-- Name: exams exams_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.exams
    ADD CONSTRAINT exams_pkey PRIMARY KEY (id);


--
-- Name: favorite_vocabularies favorite_vocabularies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.favorite_vocabularies
    ADD CONSTRAINT favorite_vocabularies_pkey PRIMARY KEY (id);


--
-- Name: guest_attempts guest_attempts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.guest_attempts
    ADD CONSTRAINT guest_attempts_pkey PRIMARY KEY (id);


--
-- Name: part_time_logs part_time_logs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.part_time_logs
    ADD CONSTRAINT part_time_logs_pkey PRIMARY KEY (id);


--
-- Name: question_related_videos question_related_videos_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.question_related_videos
    ADD CONSTRAINT question_related_videos_pkey PRIMARY KEY (question_id, order_index);


--
-- Name: questions questions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_pkey PRIMARY KEY (id);


--
-- Name: reading_answers reading_answers_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_answers
    ADD CONSTRAINT reading_answers_pkey PRIMARY KEY (id);


--
-- Name: reading_answers reading_answers_question_id_option_key_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_answers
    ADD CONSTRAINT reading_answers_question_id_option_key_key UNIQUE (question_id, option_key);


--
-- Name: reading_blogs reading_blogs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_blogs
    ADD CONSTRAINT reading_blogs_pkey PRIMARY KEY (id);


--
-- Name: reading_questions reading_questions_blog_id_order_index_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_questions
    ADD CONSTRAINT reading_questions_blog_id_order_index_key UNIQUE (blog_id, order_index);


--
-- Name: reading_questions reading_questions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_questions
    ADD CONSTRAINT reading_questions_pkey PRIMARY KEY (id);


--
-- Name: reading_topics reading_topics_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_topics
    ADD CONSTRAINT reading_topics_pkey PRIMARY KEY (id);


--
-- Name: reading_topics reading_topics_slug_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_topics
    ADD CONSTRAINT reading_topics_slug_key UNIQUE (slug);


--
-- Name: reading_vocabularies reading_vocabularies_blog_id_order_index_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_vocabularies
    ADD CONSTRAINT reading_vocabularies_blog_id_order_index_key UNIQUE (blog_id, order_index);


--
-- Name: reading_vocabularies reading_vocabularies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_vocabularies
    ADD CONSTRAINT reading_vocabularies_pkey PRIMARY KEY (id);


--
-- Name: sub_details sub_details_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_details
    ADD CONSTRAINT sub_details_pkey PRIMARY KEY (id);


--
-- Name: submissions submissions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.submissions
    ADD CONSTRAINT submissions_pkey PRIMARY KEY (id);


--
-- Name: part_time_logs uk_part_time_logs_submission_part; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.part_time_logs
    ADD CONSTRAINT uk_part_time_logs_submission_part UNIQUE (submission_id, part_id);


--
-- Name: users ukr43af9ap4edm43mmtq01oddj6; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT ukr43af9ap4edm43mmtq01oddj6 UNIQUE (username);


--
-- Name: videos uq_videos_position; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.videos
    ADD CONSTRAINT uq_videos_position UNIQUE ("position");


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: videos videos_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.videos
    ADD CONSTRAINT videos_pkey PRIMARY KEY (id);


--
-- Name: vocabularies vocabularies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.vocabularies
    ADD CONSTRAINT vocabularies_pkey PRIMARY KEY (id);


--
-- Name: idx_consultation_requests_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_consultation_requests_date ON public.consultation_requests USING btree (date_request DESC, id DESC);


--
-- Name: idx_consultation_requests_status_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_consultation_requests_status_date ON public.consultation_requests USING btree (status, date_request DESC, id DESC);


--
-- Name: idx_exam_parts_exam; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_exam_parts_exam ON public.exam_parts USING btree (exam_id);


--
-- Name: idx_exams_status_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_exams_status_created ON public.exams USING btree (status, created_at);


--
-- Name: idx_exams_video_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_exams_video_type ON public.exams USING btree (video_id, exam_type);


--
-- Name: idx_favorite_vocabularies_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_favorite_vocabularies_user ON public.favorite_vocabularies USING btree (user_id);


--
-- Name: idx_guest_attempts_exam; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_guest_attempts_exam ON public.guest_attempts USING btree (exam_id, started_at);


--
-- Name: idx_guest_attempts_started; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_guest_attempts_started ON public.guest_attempts USING btree (started_at);


--
-- Name: idx_question_related_videos_video; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_question_related_videos_video ON public.question_related_videos USING btree (video_id);


--
-- Name: idx_questions_exam; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_questions_exam ON public.questions USING btree (exam_id);


--
-- Name: idx_questions_part; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_questions_part ON public.questions USING btree (part_id);


--
-- Name: idx_reading_answers_one_correct; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_reading_answers_one_correct ON public.reading_answers USING btree (question_id) WHERE is_correct;


--
-- Name: idx_reading_blogs_status_published; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_reading_blogs_status_published ON public.reading_blogs USING btree (status, published_at DESC, id);


--
-- Name: idx_reading_blogs_topic_status_published; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_reading_blogs_topic_status_published ON public.reading_blogs USING btree (topic_id, status, published_at DESC, id);


--
-- Name: idx_sub_details_submission; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sub_details_submission ON public.sub_details USING btree (submission_id);


--
-- Name: idx_submissions_user_exam_mode; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_submissions_user_exam_mode ON public.submissions USING btree (user_id, exam_id, mode, started_at);


--
-- Name: idx_submissions_user_mode_submitted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_submissions_user_mode_submitted ON public.submissions USING btree (user_id, mode, submitted_at);


--
-- Name: idx_videos_position_order; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_videos_position_order ON public.videos USING btree (position_chapter, position_lesson, created_at, id);


--
-- Name: idx_vocabularies_video; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_vocabularies_video ON public.vocabularies USING btree (video_id);


--
-- Name: uk_favorite_vocabularies_user_word_meaning; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_favorite_vocabularies_user_word_meaning ON public.favorite_vocabularies USING btree (user_id, lower(btrim((word)::text)), lower(btrim(meaning)));


--
-- Name: uq_question_related_videos_question_video; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_question_related_videos_question_video ON public.question_related_videos USING btree (question_id, video_id);


--
-- Name: sub_details fk1hcdnn239qy7w4sax2i4kvvtk; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_details
    ADD CONSTRAINT fk1hcdnn239qy7w4sax2i4kvvtk FOREIGN KEY (question_id) REFERENCES public.questions(id);


--
-- Name: submissions fk4ji8enehl5vk8s0w7c5lnjpdj; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.submissions
    ADD CONSTRAINT fk4ji8enehl5vk8s0w7c5lnjpdj FOREIGN KEY (exam_id) REFERENCES public.exams(id);


--
-- Name: questions fk6hp4oow4kmg7nade7lltgxj9o; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT fk6hp4oow4kmg7nade7lltgxj9o FOREIGN KEY (part_id) REFERENCES public.exam_parts(id);


--
-- Name: submissions fk760bgu69957phd7hax608jdms; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.submissions
    ADD CONSTRAINT fk760bgu69957phd7hax608jdms FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: exams fk_exams_video; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.exams
    ADD CONSTRAINT fk_exams_video FOREIGN KEY (video_id) REFERENCES public.videos(id) ON DELETE SET NULL;


--
-- Name: favorite_vocabularies fk_favorite_vocabularies_user; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.favorite_vocabularies
    ADD CONSTRAINT fk_favorite_vocabularies_user FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: question_related_videos fk_question_related_videos_question; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.question_related_videos
    ADD CONSTRAINT fk_question_related_videos_question FOREIGN KEY (question_id) REFERENCES public.questions(id) ON DELETE CASCADE;


--
-- Name: question_related_videos fk_question_related_videos_video; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.question_related_videos
    ADD CONSTRAINT fk_question_related_videos_video FOREIGN KEY (video_id) REFERENCES public.videos(id) ON DELETE CASCADE;


--
-- Name: submissions fk_submissions_active_part; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.submissions
    ADD CONSTRAINT fk_submissions_active_part FOREIGN KEY (active_part_id) REFERENCES public.exam_parts(id) ON DELETE SET NULL;


--
-- Name: part_time_logs fkcitgf8d3i43vpyky8b3jub87l; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.part_time_logs
    ADD CONSTRAINT fkcitgf8d3i43vpyky8b3jub87l FOREIGN KEY (part_id) REFERENCES public.exam_parts(id);


--
-- Name: sub_details fkg2buw799ighoni8brhbe6iur2; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_details
    ADD CONSTRAINT fkg2buw799ighoni8brhbe6iur2 FOREIGN KEY (submission_id) REFERENCES public.submissions(id);


--
-- Name: part_time_logs fkh8h1fm1tqw571j9t5w38a3mmi; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.part_time_logs
    ADD CONSTRAINT fkh8h1fm1tqw571j9t5w38a3mmi FOREIGN KEY (submission_id) REFERENCES public.submissions(id);


--
-- Name: exam_parts fkoaatrl2g1ilngixfntbnqknnh; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.exam_parts
    ADD CONSTRAINT fkoaatrl2g1ilngixfntbnqknnh FOREIGN KEY (exam_id) REFERENCES public.exams(id);


--
-- Name: vocabularies fkqao2bdx8ebuy235218ao9q6hg; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.vocabularies
    ADD CONSTRAINT fkqao2bdx8ebuy235218ao9q6hg FOREIGN KEY (video_id) REFERENCES public.videos(id);


--
-- Name: questions fkrk78bmt53fns7np8casqa3q44; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT fkrk78bmt53fns7np8casqa3q44 FOREIGN KEY (exam_id) REFERENCES public.exams(id);


--
-- Name: reading_answers reading_answers_question_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_answers
    ADD CONSTRAINT reading_answers_question_id_fkey FOREIGN KEY (question_id) REFERENCES public.reading_questions(id) ON DELETE CASCADE;


--
-- Name: reading_blogs reading_blogs_topic_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_blogs
    ADD CONSTRAINT reading_blogs_topic_id_fkey FOREIGN KEY (topic_id) REFERENCES public.reading_topics(id);


--
-- Name: reading_questions reading_questions_blog_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_questions
    ADD CONSTRAINT reading_questions_blog_id_fkey FOREIGN KEY (blog_id) REFERENCES public.reading_blogs(id) ON DELETE CASCADE;


--
-- Name: reading_vocabularies reading_vocabularies_blog_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reading_vocabularies
    ADD CONSTRAINT reading_vocabularies_blog_id_fkey FOREIGN KEY (blog_id) REFERENCES public.reading_blogs(id) ON DELETE CASCADE;


--
-- PostgreSQL database dump complete
--


