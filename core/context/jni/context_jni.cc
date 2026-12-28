// [INPUT]: 依赖 context_order.h 的 ContextOrder。
// [OUTPUT]: 提供按序号训练、撤销、删词和排序，作为 libkotomo_context.so 给 com.yuanzhe.kotomo.engine.ContextOrder 的 JNI 入口。
// [POS]: core/context 与 Kotlin 的唯一边界。所有异常在这里变成空结果，不会穿过 JNI。不写日志。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#include <jni.h>

#include <cstdint>

#include <memory>
#include <string>

#include "context_order.h"

namespace {

using kotomo::context::ContextOrder;

/// 拷贝一个 Java 字节数组；空引用得到空串。
std::string Bytes(JNIEnv* env, jbyteArray array) {
  if (array == nullptr) return {};
  std::string bytes(static_cast<size_t>(env->GetArrayLength(array)), '\0');
  if (!bytes.empty()) {
    env->GetByteArrayRegion(array, 0, static_cast<jsize>(bytes.size()),
                            reinterpret_cast<jbyte*>(bytes.data()));
  }
  return bytes;
}

}  // namespace

extern "C" {

/// 打开 `directory`（UTF-8 路径）里的 Mitsu 数据。
/// Returns: 句柄；数据缺失、损坏或内存不足时为 0。
JNIEXPORT jlong JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeOpen(
    JNIEnv* env, jclass, jbyteArray directory) {
  try {
    return reinterpret_cast<jlong>(new ContextOrder(Bytes(env, directory)));
  } catch (...) {
    return 0;
  }
}

/// 传入同组候选的 UTF-8 字节，返回排列。
JNIEXPORT jintArray JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeRank(
    JNIEnv* env, jclass, jlong handle, jbyteArray raw, jobjectArray entries,
    jbyteArray left, jbyteArray right) {
  auto* order = reinterpret_cast<ContextOrder*>(handle);
  if (!order || !entries) return nullptr;
  try {
    const jsize size = env->GetArrayLength(entries);
    if (size < 2 || size > 64) return nullptr;
    std::vector<std::string> words;
    words.reserve(size);
    for (jsize i = 0; i < size; ++i) {
      auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(entries, i));
      if (!bytes) return nullptr;
      words.push_back(Bytes(env, bytes));
      env->DeleteLocalRef(bytes);
    }
    const auto permutation = order->Rank(Bytes(env, raw), words, Bytes(env, left), Bytes(env, right));
    std::vector<jint> indices(permutation.begin(), permutation.end());
    auto result = env->NewIntArray(size);
    if (!result || indices.size() != words.size()) return nullptr;
    env->SetIntArrayRegion(result, 0, size, indices.data());
    return result;
  } catch (...) {
    return nullptr;
  }
}

/// 仅有效训练返回非零序号。
JNIEXPORT jlong JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeTrain(
    JNIEnv* env, jclass, jlong handle, jbyteArray raw, jbyteArray chosen, jbyteArray other,
    jbyteArray left, jbyteArray right) {
  auto* order = reinterpret_cast<ContextOrder*>(handle);
  if (!order) return 0;
  try {
    return order->Train(Bytes(env, raw), Bytes(env, chosen), Bytes(env, other),
                        Bytes(env, left), Bytes(env, right));
  } catch (...) {
    return 0;
  }
}

/// 旧序号不消耗当前撤销点。
JNIEXPORT jboolean JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeUndo(
    JNIEnv*, jclass, jlong handle, jlong id) {
  auto* order = reinterpret_cast<ContextOrder*>(handle);
  try {
    return order && order->Undo(id);
  } catch (...) {
    return false;
  }
}

/// 恢复、原生删词或只读导出。空快照有效，异常返回 null。
JNIEXPORT jbyteArray JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeProfile(
    JNIEnv* env, jclass, jlong handle, jbyteArray data, jbyteArray word) {
  auto* order = reinterpret_cast<ContextOrder*>(handle);
  if (!order) return nullptr;
  try {
    if (data) order->Restore(Bytes(env, data));
    const auto text = word ? order->WithoutWord(Bytes(env, word)) : order->Snapshot();
    auto result = env->NewByteArray(static_cast<jsize>(text.size()));
    if (result && !text.empty()) env->SetByteArrayRegion(result, 0, static_cast<jsize>(text.size()),
                                                       reinterpret_cast<const jbyte*>(text.data()));
    return result;
  } catch (...) {
    return nullptr;
  }
}

/// 丢弃上一次输入的缓存和上下文；忽略 0。
JNIEXPORT void JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeForget(JNIEnv*, jclass,
                                                                                jlong handle) {
  if (auto* order = reinterpret_cast<ContextOrder*>(handle)) order->Forget();
}

/// 关闭句柄并解除数据映射；忽略 0。
JNIEXPORT void JNICALL Java_com_yuanzhe_kotomo_engine_ContextOrder_nativeClose(JNIEnv*, jclass,
                                                                               jlong handle) {
  delete reinterpret_cast<ContextOrder*>(handle);
}

}  // extern "C"
