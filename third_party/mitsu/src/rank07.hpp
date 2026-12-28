/**
 * [INPUT]: 只读模型、搭配和个人偏好。
 * [OUTPUT]: 每个宿主下标的独立证据及稳定首选。
 * [POS]: 重排与主译码共享模型，不调用主译码。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#pragma once
#include "pairs07.hpp"
namespace mitsu {
/** 只前移唯一胜者，避免打乱后续候选。 */
inline void promote(std::vector<RankScore>& rows,const std::vector<string>& words,uint64_t repeated){
    if(rows.size()<2)return;
    float strongest=0;
    for(auto& a:rows)strongest=std::max(strongest,a.context);
    // 强证据只允许有限个性化修正，误触不能翻转明确结论。
    float bound=strongest>=1.5f?.36f:3.4f;
    auto value=[&](auto& a){
        float cap=(repeated>>a.index)&1?3.4f:bound;
        return a.context+std::clamp(a.personal,-bound,cap);
    };
    auto best=std::max_element(rows.begin(),rows.end(),[&](auto& a,auto& b){return value(a)<value(b);});
    if(best==rows.begin()||value(*best)<.16f)return;
    float gap=strongest>0?.55f:.24f;
    for(auto& a:rows)if(words[a.index]!=words[best->index]&&value(*best)-value(a)<gap)return;
    std::rotate(rows.begin(),best,best+1);
}
/** 只采纳当前跨度的提示和相同结尾的局部提示。 */
template<class State>
std::vector<RankScore> rankHost(State& p,const string& key,const std::vector<string>& words,SV left,SV right,bool personal){
    std::vector<RankScore> out;
    out.reserve(words.size());
    for(unsigned i=0;i<words.size();i++)out.push_back({i,0,0});
    if(!left.empty()||!right.empty()){
        auto sem=p.encoder.semantic(string(tail(left,1024))+" "+string(right.substr(0,1023)));
        auto plan=p.language.plan(key,left,right,true,true,true,&p.encoder,&sem);
        addUsage(p.lex,plan,key,left,right);
        nearPlan(p.lex,plan,key,left,right,true,true);
        bool local=std::any_of(plan.begin(),plan.end(),[&](auto& h){return h.local&&!h.begin&&h.end==key.size();});
        auto cues=p.pairs?PairTable::cues(left,right):PairTable::Cues{};
        for(auto& a:out){
            auto& w=words[a.index];
            if(p.pairs)a.context=p.pairs->score(w,cues);
            for(auto& h:plan)if(h.end==key.size()){
                if(!h.begin&&w==h.text)a.context=std::max(a.context,h.gain);
                else if(h.begin&&h.local&&h.text.size()>=6&&w.ends_with(h.text))
                    a.context=std::max(a.context,std::min(2.6f,h.gain*.65f));
            }
            if(!local&&(sem.used>=2||(sem.used&&left.size()+right.size()>=85))){
                float score=p.encoder.support(sem,w);
                if(score>1.8f)a.context=std::max(a.context,score+.55f);
            }
        }
        // 与 suggest 共享左文标签，只有命中标签才运行小模型。
        std::vector<float> logits;
        for(char lang:{'Z','J'}){
            auto k=lang=='J'?fullKana(key):key;
            p.lex.each(p.lex.walk(p.lex.step(0,lang),k),64,[&](SV w,float,Byte tag){
                if(tag==255||left.empty()||local||sem.used<2)return;
                for(auto& a:out)if(words[a.index]==w){
                    if(logits.empty())logits=p.ranker.infer(left);
                    if(tag<logits.size()&&logits[tag]>4)
                        a.context=std::max(a.context,std::min(3.5f,(logits[tag]-2.3f)*.62f));
                }
            });
        }
    }
    uint64_t repeated=0;
    if(personal)p.preferences.gains(p.encoder,key,left,right,[&](auto& w,float gain,bool learned){
        for(auto& a:out)if(words[a.index]==w){
            a.personal=gain;
            if(learned)repeated|=uint64_t(1)<<a.index;
        }
    });
    promote(out,words,repeated);
    return out;
}
}
