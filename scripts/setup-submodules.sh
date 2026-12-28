#!/usr/bin/env bash
# =============================================================================
# [INPUT]: .gitmodules 的路径与地址；build-lock.json 记录的上游提交（下面的表与它一致）
# [OUTPUT]: 在当前 git 仓库里登记 11 个子模块，并检出到锁定的提交
# [POS]: 源码包不带 git 元数据。从源码包新建仓库时，先运行本脚本，恢复子模块和它们的版本
# [PROTOCOL]: 变更时更新此头部，然后检查 CLAUDE.md
# =============================================================================
# 用法：在仓库根目录 `git init` 之后运行 `bash scripts/setup-submodules.sh`。
# 已经登记过的子模块会跳过，只检出到锁定的提交。移动上游时同步改 build-lock.json 和下表。
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"

# 路径 | 地址 | build-lock.json 中锁定的提交
while IFS='|' read -r path url commit; do
  [ -z "$path" ] && continue
  if [ ! -e "$path/.git" ]; then
    rmdir "$path" 2>/dev/null || true
    git submodule add --force "$url" "$path"
  fi
  git -C "$path" fetch --quiet origin "$commit" || git -C "$path" fetch --quiet origin
  git -C "$path" checkout --quiet "$commit"
  git add "$path"
  echo "ok  $path @ ${commit:0:12}"
done <<'EOF'
third_party/librime|https://github.com/rime/librime|33e78140250125871856cdc5b42ddc6a5fcd3cd4
third_party/leveldb|https://github.com/google/leveldb|99b3c03b3284f5886f9ef9a4ef703d57373e61be
third_party/marisa-trie|https://github.com/s-yata/marisa-trie|3e87d53b78e15f2f43783d5e376561a8c9722051
third_party/yaml-cpp|https://github.com/jbeder/yaml-cpp|56e3bb550c91fd7005566f19c079cb7a503223cf
third_party/opencc|https://github.com/BYVoid/OpenCC|025f371dc76b598d77384fbdab90c937471844d8
third_party/rime-luna-pinyin|https://github.com/rime/rime-luna-pinyin|56b934b099dfbeab842320f13aa8b461a6ab3e42
third_party/rime-prelude|https://github.com/rime/rime-prelude|082425ea0684bca36474415d4a0e8db9b016487e
third_party/rime-essay|https://github.com/rime/rime-essay|054920de4f54c9e5994276a96a4fc2a35cb51aa3
third_party/rime-stroke|https://github.com/rime/rime-stroke|1e8fff9b9494ddec23b0cbc526bcfd8171a6fd48
third_party/heliboard|https://github.com/HeliBorg/HeliBoard.git|0c60dffb03a4e2e7a37cb82210f5299f93c03979
third_party/mozc|https://github.com/google/mozc.git|0136c35782536cb43d710575c311cd4185982738
EOF

git submodule update --init --recursive
echo "done: 11 submodules pinned; commit them with \`git commit -m \"Add submodules\"\`"
