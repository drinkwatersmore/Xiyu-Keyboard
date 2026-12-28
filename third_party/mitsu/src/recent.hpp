/**
 * [INPUT]: 键、容量与内存表。
 * [OUTPUT]: 访问时钟、单行回滚和按访问顺序导出。
 * [POS]: 共享拼写和候选两级淘汰逻辑。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#pragma once
#include <map>
#include <optional>
#include "core.hpp"
namespace mitsu {
/** 拒绝过长编码、孤立续字节、代理项和越界码点。 */
inline bool validProfileText(SV s){
    for(size_t i=0;i<s.size();){
        Byte x=s[i++];
        if(x<128){if(!x)return false;continue;}
        if(x<194||x>244)return false;
        unsigned n=x<224?1:x<240?2:3;
        if(s.size()-i<n)return false;
        Byte y=s[i];
        if((x==224&&y<160)||(x==237&&y>=160)||(x==240&&y<144)||(x==244&&y>=144))return false;
        while(n--)if((Byte(s[i++])&192)!=128)return false;
    }
    return true;
}
/** 时钟随行保存，读取不重排底层容器。 */
template<class Value,size_t Capacity> class Recent {
    struct Row {Value value{};mutable uint64_t age=0;};
    std::map<string,Row> data;
    mutable uint64_t clock=0;
    /** 只在满表插入时寻找最久未用的行。 */
    auto oldest()const{
        return std::min_element(data.begin(),data.end(),[](auto& a,auto& b){return a.second.age<b.second.age;});
    }
public:
    struct Delta {string key,previous;std::optional<Row> saved;};
    /** 保存即将修改或淘汰的一行。 */
    Delta checkpoint(const string& key)const{
        auto it=data.find(key);
        if(it==data.end()&&data.size()==Capacity)it=oldest();
        if(it==data.end())return {key,{},{}};
        return {key,it->first,it->second};
    }
    /** 恢复原行，保留其他拼写的访问时间。 */
    void undo(Delta&& d){
        data.erase(d.key);
        if(d.saved)data.emplace(d.previous,std::move(*d.saved));
    }
    /** 插入前先淘汰。 */
    Value& touch(const string& key){
        if(full()&&!has(key))data.erase(oldest());
        auto& row=data[key];row.age=++clock;return row.value;
    }
    /** 只刷新已存在的键。 */
    const Value* lookup(const string& key)const{
        auto it=data.find(key);if(it==data.end())return nullptr;
        it->second.age=++clock;return &it->second.value;
    }
    bool has(const string& key)const{return data.count(key);}
    bool full()const{return data.size()>=Capacity;}
    bool empty()const{return data.empty();}
    bool erase(const string& k){return data.erase(k);}
    /** 顺序写入以便导入时重建时钟。 */
    template<class F>void ordered(F emit)const{
        std::vector<typename decltype(data)::const_iterator> v;
        for(auto it=data.begin();it!=data.end();++it)v.push_back(it);
        std::sort(v.begin(),v.end(),[](auto a,auto b){return a->second.age<b->second.age;});
        for(auto it:v)emit(it->first,it->second.value);
    }
    /** 遍历不刷新时间。 */
    template<class F>void each(F f)const{
        for(auto& [k,r]:data)f(k,r.value);
    }
    /** 遗忘时清理空行。 */
    template<class F>void removeIf(F f){
        for(auto it=data.begin();it!=data.end();){
            if(f(it->first,it->second.value))it=data.erase(it);
            else ++it;
        }
    }
};
}
