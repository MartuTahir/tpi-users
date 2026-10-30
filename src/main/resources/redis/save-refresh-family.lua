-- KEYS: token, family metadata, revoked marker. ARGV: JSON, ttl(ms), legacy maximum(ms).
-- Redis TIME is shared by all issuers. Metadata and token have the same horizon.
local data = cjson.decode(ARGV[1])
local ttl = tonumber(ARGV[2])
if ttl <= 0 then return redis.error_reply('Invalid refresh lifetime') end
if redis.call('EXISTS', KEYS[3]) == 1 then return 0 end
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local horizon = now + ttl
local previous = redis.call('GET', KEYS[2])
if previous then
    local family = cjson.decode(previous)
    if family.userId ~= data.userId or family.sid ~= data.sid then
        return redis.error_reply('Refresh family ownership mismatch')
    end
    horizon = math.max(horizon, tonumber(family.expiresAt))
else
    -- Unknown families may already contain a legacy token issued with the old maximum.
    horizon = math.max(horizon, now + tonumber(ARGV[3]))
end
local family = {userId=data.userId, sid=data.sid, expiresAt=horizon}
redis.call('SET', KEYS[2], cjson.encode(family), 'PXAT', horizon)
redis.call('SET', KEYS[1], ARGV[1], 'PX', ttl)
return 1
