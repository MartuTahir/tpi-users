-- KEYS: family metadata, tombstone. ARGV: bounded legacy fallback(ms).
-- Ownership comes only from server-side metadata, never the refresh request.
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local raw = redis.call('GET', KEYS[1])
local horizon = now + tonumber(ARGV[1])
local family = nil
if raw then
    family = cjson.decode(raw)
    horizon = tonumber(family.expiresAt)
end
local remaining = redis.call('PTTL', KEYS[2])
if remaining == -1 then
    -- Repair an immortal legacy marker to a bounded conservative horizon.
    horizon = math.max(horizon, now + tonumber(ARGV[1]))
elseif remaining > 0 then
    horizon = math.max(horizon, now + remaining)
end
horizon = math.max(horizon, now + 1)
redis.call('SET', KEYS[2], '1', 'PXAT', horizon)
if family then
    local key = 'session:' .. family.userId .. ':' .. family.sid
    local session = redis.call('GET', key)
    if session then
        -- Do not close a SID whose metadata belongs to another family.
        local metadata = cjson.decode(session)
        if metadata.familyId == ARGV[2] then
            redis.call('DEL', key)
            redis.call('ZREM', 'sessions:' .. family.userId, family.sid)
        end
    end
end
return horizon
