// Test supervisor only. Drop supplemental groups and UID before loading a worker.
const [uid,gid,module,...args]=process.argv.slice(2);process.setgroups([20000]);process.setgid(Number(gid));process.setuid(Number(uid));process.argv=[process.argv[0],module,...args];await import(module);
