-- Fixed-window counter: INCR + EXPIRE in one round trip, atomically, so no request
-- can observe the count between the increment and the expiry being set (which would
-- otherwise let a key survive forever if the process died in that gap).
--
-- KEYS[1] = rate limit key, e.g. "ratelimit:{subject}"
-- ARGV[1] = window size in seconds
-- ARGV[2] = capacity (max requests allowed per window)
--
-- Returns {allowed (1/0), remaining, seconds until the window resets}

local key = KEYS[1]
local window = tonumber(ARGV[1])
local capacity = tonumber(ARGV[2])

local current = redis.call('INCR', key)
if current == 1 then
    redis.call('EXPIRE', key, window)
end

local ttl = redis.call('TTL', key)
if ttl < 0 then
    -- Defensive: a key without a TTL (e.g. restored from an RDB snapshot mid-window)
    -- would otherwise rate-limit forever. Re-arm the expiry.
    redis.call('EXPIRE', key, window)
    ttl = window
end

local allowed = 1
if current > capacity then
    allowed = 0
end

local remaining = capacity - current
if remaining < 0 then
    remaining = 0
end

return {allowed, remaining, ttl}
