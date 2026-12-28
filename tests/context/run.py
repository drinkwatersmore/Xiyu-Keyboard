"""[INPUT]: 转换基线、补充上下文及外部冻结题。
[OUTPUT]: 在构建目录生成逐题名次、汇总与回退清单。
[POS]: Windows 主机入口。只修改构建副本。
[PROTOCOL]: Update this header on change, then check AGENTS.md
"""
import hashlib
import math
import shutil
import subprocess
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / 'tests/context'
TOOLS = Path.home() / '.cache/codex-runtimes/codex-primary-runtime/dependencies'
ZIG = ROOT / 'build/context-host/tools/ziglang/zig.exe'
GIT = shutil.which('git') or TOOLS / 'native/git/cmd/git.exe'


def lines(path):
    """保留空字段和空格。"""
    return [line.split('\t') for line in path.read_text('utf8').splitlines()
            if line and not line.startswith('#')]


def write(path, rows):
    """用固定换行写出可逐行比较的结果。"""
    path.write_text(''.join('\t'.join(map(str, r)) + '\n' for r in rows), 'utf8', newline='\n')


def samples(out):
    """显示列表取自仓库；代理题只在本地读入，不复制到测试目录。"""
    conv = ROOT / 'tests/conversion'
    corpus = {r[0]: r for r in lines(conv / 'corpus.tsv')}
    shown = {r[0]: r[3].split(' / ') for r in lines(conv / 'baseline.tsv')}
    cases = []
    for key, left, right, target in lines(HERE / 'prompts.tsv')[1:]:
        _, mode, _, raw, *_ = corpus[key]
        cases.append((key, mode, raw.lower().replace(' ', '').replace("'", ''),
                      left, right, target, shown[key]))
    frozen = ROOT / 'Mitsu070/Mitsu/tests'
    for name, digest in [('blind', '9092f5b2e4e135b961b93289efc7bb9448f7cbd4b7f7bc810fb4cb99c22deff6'),
                         ('transfer', 'c0197334e0d71cff36b278efd48d747d4b2b6c7d56bbbf976393401fa462ed12')]:
        if hashlib.sha256((frozen / f'{name}.tsv').read_bytes()).hexdigest() != digest:
            raise ValueError(name)
    for i, (lang, raw, left, right, target, *words) in enumerate(lines(frozen / 'blind.tsv'), 1):
        cases.append((f'B{i:03}', 'proxy-' + lang, raw, left, right, target, words))
    if len({r[0] for r in cases}) != len(cases) or any(
            target not in words or not 2 <= len(words) <= 12 for *_, target, words in cases):
        raise ValueError('invalid case')
    write(out / 'inputs.tsv', [(key, raw, left, right, *words)
                               for key, _, raw, left, right, _, words in cases])
    write(out / 'learn.tsv', [(f'L{i:02}', *r)
                              for i, r in enumerate(lines(frozen / 'transfer.tsv'), 1)])
    return cases


def build(out, src, patched):
    """仅对 0.7 的构建副本应用产品补丁，复用相同编译参数。"""
    out.mkdir(exist_ok=True, parents=True)
    engine = src / 'src/engine.cpp'
    if patched:
        shutil.copyfile(engine, out / 'engine.cpp')
        shutil.copyfile(src / 'include/mitsu.hpp', out / 'mitsu.hpp')
        subprocess.run([GIT, 'apply', '--no-index', ROOT / 'patches/mitsu/0001-ranking-only.patch'],
                       cwd=out, check=True)
        engine = out / 'engine.cpp'
    cmd = [ZIG, 'c++', '-std=c++20', '-O2', '-UNDEBUG', '-I', HERE, '-I', ROOT / 'core/context',
           '-I', out if patched else src / 'include', '-I', src / 'src']
    for path in [engine, ROOT / 'core/context/context_order.cc', HERE / 'replay.cc',
                 ROOT / 'core/context/context_order_test.cc']:
        subprocess.run([*cmd, '-c', path, '-o', out / (path.stem + '.o')], check=True)
    for name in ['replay', 'context_order_test']:
        subprocess.run([ZIG, 'c++', 'engine.o', 'context_order.o', name + '.o',
                        '-lpsapi', '-o', name + '.exe'], cwd=out, check=True)


def evaluate(out, assets):
    """按原序号验证完整排列；同组单次调用耗时取最近秩分位数。"""
    cases = samples(out)
    result = subprocess.check_output([out / 'replay.exe', assets, out / 'inputs.tsv',
                                      out / 'learn.tsv'], encoding='utf8').splitlines()
    if len(result) != len(cases) + 161:
        raise ValueError('incomplete replay')
    detail = [('id', 'mode', 'before', 'after', 'indices')]
    times = defaultdict(list)
    for (key, mode, _, _, _, target, words), line in zip(cases, result):
        actual, indices, *ns = line.split('\t')
        order = list(map(int, indices.rstrip(',').split(',')))
        if actual != key or sorted(order) != list(range(len(words))) or len(ns) != 20:
            raise ValueError(key)
        after = [words[i] for i in order].index(target) + 1
        detail.append((key, mode, words.index(target)+1, after, indices.rstrip(',')))
        times[mode].extend(map(int, ns))
        times['proxy' if mode.startswith('proxy-') else 'display'].extend(map(int, ns))
    peak = int(result[len(cases)].split('\t')[1])
    for line in result[len(cases)+1:]:
        key, first = line.split('\t')
        _, j, k = key.split('-')
        mode = ['same', 'rewrite'][int(k)]
        detail.append((key, mode, int(j)+1, 1 + int(j != first), first))
    write(out / 'results.tsv', detail)
    summary = [('mode', 'n', 'raw1', 'top1', 'raw3', 'top3', 'fix1', 'loss1',
                'p50_us', 'p99_us', 'max_us', 'process_peak_bytes')]
    for mode in [*times, 'same', 'rewrite']:
        groups = {'proxy': ['proxy-Z', 'proxy-J'],
                  'display': ['chinese', 'english', 'japanese', 'mixed']}
        ranks = [(a, b) for _, m, a, b, _ in detail[1:] if m in groups.get(mode, [mode])]
        t = sorted(times[mode])
        stats = [t[math.ceil(q*len(t))-1]/1000 for q in (.5, .99, 1)] if t else ['-']*3
        summary.append((mode, len(ranks), *(sum(r[i] <= k for r in ranks)
                        for k in (1, 3) for i in (0, 1)), sum(b == 1 < a for a, b in ranks),
                        sum(a == 1 < b for a, b in ranks), *stats, peak if t else '-'))
    write(out / 'summary.tsv', summary)
    print((out / 'summary.tsv').read_text())
    baseline = HERE / 'baseline.tsv'
    if baseline.exists():
        old = lines(baseline)
        new = lines(out / 'results.tsv')
        if [r[:3] for r in old] != [r[:3] for r in new]:
            raise ValueError('baseline inputs changed')
        write(out / 'changes.tsv', [('id', 'old', 'new', 'delta')] +
              [(a[0], a[3], b[3], int(b[3])-int(a[3]))
               for a, b in zip(old, new) if a != b])
    subprocess.run([out / 'context_order_test.exe', assets], check=True)


if __name__ == '__main__':
    work = ROOT / 'build/context-host/070'
    source = ROOT / 'third_party/mitsu'
    build(work, source, True)
    evaluate(work, source / 'assets')
