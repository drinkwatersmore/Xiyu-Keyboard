#pragma once
#include "sentence.hpp"
namespace mitsu {
// G maps a spelling plus side and neighbour to up to 8 rule bits.
// The left and right masks must share a bit. Wildcards have their own rows.
inline SV usageTarget(const Lexicon& lex,U stem,SV left,SV right){
    struct Set { U mask=0; SV targets[8]{}; };
    auto load=[&](U node){
        Set s;
        lex.each(node,8,[&](SV text,float value,Byte){
            U m=U(value*20+.5f);
            s.mask|=m;
            for(unsigned i=0;i<8;i++)if(m&(1u<<i))s.targets[i]=text;
        });
        return s;
    };
    U a=lex.step(stem,'L'),b=lex.step(stem,'R');
    if(!a || !b)return {};
    Set x=left.empty()?Set{}:load(lex.walk(a,left));
    Set y=right.empty()?Set{}:load(lex.walk(b,right));
    U both=x.mask&y.mask;
    U bits=both?both:((x.mask&load(b).mask)|(y.mask&load(a).mask));
    SV word;
    for(unsigned i=0;i<8;i++)if(bits&(1u<<i)){
        SV t=x.targets[i].empty()?y.targets[i]:x.targets[i];
        if(!word.empty() && t!=word)return {};
        word=t;
    }
    return word;
}
inline void addUsage(const Lexicon& lex,SentenceModel::Plan& plan,SV raw,SV before,SV after){
    auto token=[](char c){return letter(c)||c=='\'';};
    auto previous=[&](SV text){
        while(text.ends_with(' '))text.remove_suffix(1);
        size_t i=text.size();while(i && token(text[i-1]))--i;
        return lower(text.substr(i));
    };
    auto following=[&](SV text){
        while(text.starts_with(' '))text.remove_prefix(1);
        size_t i=0;while(i<text.size() && token(text[i]))++i;
        return lower(text.substr(0,i));
    };
    if(raw.empty() || (before.empty()&&after.empty()&&raw.find(' ')==SV::npos))return;
    U root=lex.step(0,'G');
    if(!root)return;
    for(size_t i=0;i<raw.size();){
        if(!token(raw[i])){++i;continue;}
        size_t start=i;
        while(i<raw.size() && token(raw[i]))++i;
        if(i-start<2 || i-start>10)continue;
        U stem=lex.walk(root,raw.substr(start,i-start));
        if(!stem)continue;
        string l=previous(start?raw.substr(0,start):tail(before,96));
        string r=following(i<raw.size()?raw.substr(i):after.substr(0,96));
        SV word=usageTarget(lex,stem,l,r);
        if(word.empty())continue;
        auto pos=std::find_if(plan.begin(),plan.end(),[&](auto& h){
            return h.lang=='E' && h.begin==start && h.end==i;
        });
        SentenceModel::Choice hit{start,i,'E',word,3.4f};
        if(pos==plan.end())plan.push_back(hit);else *pos=hit;
    }
}
}
