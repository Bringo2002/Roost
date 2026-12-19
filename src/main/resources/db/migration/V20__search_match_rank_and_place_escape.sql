-- Search match, relevance rank, and the place-name escape from the
-- browsing-area box.
--
-- The filter queries call these. They are LANGUAGE sql and IMMUTABLE so
-- PostgreSQL can inline them into the caller. The match function is written
-- with LIKE (not strpos) because the trigram GIN indexes from V2 support
-- LIKE '%token%' on lower(column) and do not support strpos.
--
-- Typos use per-word trigram similarity, not a scan of the whole field.
-- A token has to be at least 6 characters, within one character of the
-- word's length, and score at least 0.5. That accepts "kilmani" for
-- "kilimani" and rejects both short lookalikes ("house" / "horse") and
-- a short word buried in a longer one ("pool" / "liverpool"). A
-- one-character transposition in a 5-letter name ("dubia" / "dubai")
-- scores about 0.33, the same as those lookalikes, so it is not accepted.
--
-- PostGIS is not introduced. The bounding-box indexes from V3 plus the
-- haversine expression already express "near this point", and a geography
-- column would not rank text or let a typed city escape that box.

CREATE OR REPLACE FUNCTION roost_like_literal(token text)
RETURNS text
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT replace(replace(replace(coalesce(token, ''), '\', '\\'), '%', '\%'), '_', '\_');
$$;

-- Substring match with LIKE metacharacters in the token treated as literal.
CREATE OR REPLACE FUNCTION roost_contains(value text, token text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT token IS NOT NULL AND btrim(token) <> ''
       AND lower(coalesce(value, '')) LIKE '%' || roost_like_literal(token) || '%' ESCAPE '\';
$$;

-- Close typo of one word in value. See the header comment for the cutoff.
CREATE OR REPLACE FUNCTION roost_typo_match(value text, token text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT token IS NOT NULL
       AND char_length(token) >= 6
       AND EXISTS (
            SELECT 1
            FROM regexp_split_to_table(lower(coalesce(value, '')), '[^[:alnum:]]+') AS w(word)
            WHERE char_length(word) >= 6
              AND abs(char_length(word) - char_length(token)) <= 1
              AND similarity(token, word) >= 0.5
       );
$$;

-- True when this token occurs in any searchable field. Typos are not
-- included; see roost_token_matches_fuzzy.
CREATE OR REPLACE FUNCTION roost_token_matches(
    title text,
    building_name text,
    location text,
    description text,
    house_type text,
    facilities text,
    token text
) RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT token IS NULL OR btrim(token) = '' OR (
        roost_contains(title, token)
        OR roost_contains(building_name, token)
        OR roost_contains(location, token)
        OR roost_contains(description, token)
        OR roost_contains(house_type, token)
        OR roost_contains(facilities, token)
    );
$$;

-- Same fields as roost_token_matches, and also a close typo in the title,
-- building name, or location. The list queries do not call this. It runs
-- only when the exact page is short, so the per-word similarity check is
-- not paid on every keystroke that already matched.
CREATE OR REPLACE FUNCTION roost_token_matches_fuzzy(
    title text,
    building_name text,
    location text,
    description text,
    house_type text,
    facilities text,
    token text
) RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT roost_token_matches(title, building_name, location, description, house_type, facilities, token)
        OR roost_typo_match(title, token)
        OR roost_typo_match(building_name, token)
        OR roost_typo_match(location, token);
$$;

-- Whole word, so a token "park" does not count as the place "Parklands".
CREATE OR REPLACE FUNCTION roost_has_word(value text, token text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT token IS NOT NULL
       AND char_length(token) >= 3
       AND strpos(
            ' ' || regexp_replace(lower(coalesce(value, '')), '[^[:alnum:]]+', ' ', 'g') || ' ',
            ' ' || token || ' '
       ) > 0;
$$;

-- A listing may leave the browsing box when the query names it:
-- a word in its location or building name, a close typo of a word in its
-- location, an exact single-word title or building name, or a multi-word
-- phrase contained in the title or building name.
-- A generic word that only appears in a description does not escape.
CREATE OR REPLACE FUNCTION roost_search_escapes_area(
    title text,
    building_name text,
    location text,
    t1 text, t2 text, t3 text, t4 text, t5 text, t6 text
) RETURNS boolean
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT COALESCE(t1, t2, t3, t4, t5, t6) IS NOT NULL
       AND (
            roost_has_word(location, t1) OR roost_has_word(location, t2) OR roost_has_word(location, t3)
            OR roost_has_word(location, t4) OR roost_has_word(location, t5) OR roost_has_word(location, t6)
            OR roost_has_word(building_name, t1) OR roost_has_word(building_name, t2) OR roost_has_word(building_name, t3)
            OR roost_has_word(building_name, t4) OR roost_has_word(building_name, t5) OR roost_has_word(building_name, t6)
            OR roost_typo_match(location, t1) OR roost_typo_match(location, t2) OR roost_typo_match(location, t3)
            OR roost_typo_match(location, t4) OR roost_typo_match(location, t5) OR roost_typo_match(location, t6)
            OR (t1 IS NOT NULL AND t2 IS NULL AND (
                lower(coalesce(title, '')) = t1 OR lower(coalesce(building_name, '')) = t1
            ))
            OR (t2 IS NOT NULL AND (
                strpos(lower(coalesce(title, '')), concat_ws(' ', t1, t2, t3, t4, t5, t6)) > 0
                OR strpos(lower(coalesce(building_name, '')), concat_ws(' ', t1, t2, t3, t4, t5, t6)) > 0
            ))
       );
$$;

CREATE OR REPLACE FUNCTION roost_token_rank(
    title text, building_name text, location text, description text, token text
) RETURNS integer
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT CASE
        WHEN token IS NULL OR btrim(token) = '' THEN 0
        ELSE
            (CASE WHEN strpos(lower(coalesce(title, '')), token) > 0 THEN 50 ELSE 0 END)
            + (CASE WHEN strpos(lower(coalesce(building_name, '')), token) > 0 THEN 40 ELSE 0 END)
            + (CASE WHEN strpos(lower(coalesce(location, '')), token) > 0 THEN 40 ELSE 0 END)
            + (CASE WHEN strpos(lower(coalesce(description, '')), token) > 0 THEN 8 ELSE 0 END)
            + (CASE
                WHEN strpos(lower(coalesce(title, '')), token) = 0
                 AND strpos(lower(coalesce(location, '')), token) = 0
                 AND strpos(lower(coalesce(building_name, '')), token) = 0
                 AND (
                    roost_typo_match(title, token)
                    OR roost_typo_match(location, token)
                    OR roost_typo_match(building_name, token)
                 )
                THEN 12
                ELSE 0
              END)
    END;
$$;

-- 0 when there is no text query, so a browse ordered by this rank keeps its
-- previous order. Exact title, then exact building name, then a location
-- that starts with the phrase, then per-token field hits. Description-only
-- hits stay below title and location hits.
CREATE OR REPLACE FUNCTION roost_search_rank(
    title text, building_name text, location text, description text,
    t1 text, t2 text, t3 text, t4 text, t5 text, t6 text
) RETURNS integer
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT CASE
        WHEN COALESCE(t1, t2, t3, t4, t5, t6) IS NULL THEN 0
        ELSE
            (CASE WHEN lower(coalesce(title, '')) = concat_ws(' ', t1, t2, t3, t4, t5, t6) THEN 1000 ELSE 0 END)
            + (CASE WHEN lower(coalesce(building_name, '')) = concat_ws(' ', t1, t2, t3, t4, t5, t6) THEN 900 ELSE 0 END)
            + (CASE
                WHEN lower(coalesce(location, '')) = concat_ws(' ', t1, t2, t3, t4, t5, t6)
                  OR lower(coalesce(location, '')) LIKE concat_ws(' ', t1, t2, t3, t4, t5, t6) || '%'
                THEN 700 ELSE 0 END)
            + (CASE
                WHEN t2 IS NOT NULL AND strpos(lower(coalesce(title, '')), concat_ws(' ', t1, t2, t3, t4, t5, t6)) > 0
                THEN 400 ELSE 0 END)
            + roost_token_rank(title, building_name, location, description, t1)
            + roost_token_rank(title, building_name, location, description, t2)
            + roost_token_rank(title, building_name, location, description, t3)
            + roost_token_rank(title, building_name, location, description, t4)
            + roost_token_rank(title, building_name, location, description, t5)
            + roost_token_rank(title, building_name, location, description, t6)
    END;
$$;
