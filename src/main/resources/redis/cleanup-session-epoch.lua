-- One indexed member at a time: never delete a post-revocation session or its index.
local raw = redis.call('GET', KEYS[1])
if not raw then
    redis.call('ZREM', KEYS[2], ARGV[1])
    return 0
end
local session = cjson.decode(raw)
local epoch = tonumber(session.epoch or 0)
if epoch >= tonumber(ARGV[2]) then return 0 end
redis.call('DEL', KEYS[1])
redis.call('ZREM', KEYS[2], ARGV[1])
return 1
