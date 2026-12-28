// [INPUT]: Mitsu Mapping 打开的只读文件描述符。
// [OUTPUT]: 提供仅限从零偏移读取整份模型的 mmap 和 munmap。
// [POS]: 仅供 Windows 主机测试。内存包含模型副本。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#pragma once
#include <cstdlib>
#include <io.h>
#define O_CLOEXEC (_O_NOINHERIT | _O_BINARY)
#define MAP_FAILED ((void*)-1)
#define MAP_PRIVATE 2
#define PROT_READ 1

/// 一次读完整个模型。短读视为失败。
inline void* mmap(void*, size_t n, int, int, int fd, int offset) {
  void* data = std::malloc(n);
  if (data && !offset && _read(fd, data, unsigned(n)) == int(n)) return data;
  std::free(data);
  return MAP_FAILED;
}

/// 释放测试进程的模型副本。
inline int munmap(void* data, size_t) {
  std::free(data);
  return 0;
}
