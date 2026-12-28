#pragma once
#include "sentence.hpp"

namespace mitsu {
// Match directional collocations inside a composition and across its edges.
// Trie keys are D+reading+L/R+clue, with the L clue in reverse code point order.
// Deliberately never search past intervening phrases, clauses or punctuation.
inline void nearPlan(const Lexicon& lex,SentenceModel::Plan& plan,SV raw,SV left,SV right,bool zh,bool ja){
    U root=lex.step(0,'D');
    if(!root || (!zh && !ja))return;
    struct Cue { SV word; float weight=0; };
    for(size_t start=0;start<raw.size();start=next(raw,start)){
        U idx=root;
        for(size_t end=start;end<raw.size();){
            if(end>start && (raw[end]==' ' || raw[end]=='\'')){++end;continue;}
            idx=lex.step(idx,Byte(raw[end++]));
            if(!idx)break;
            if(!lex.at(idx).count)continue;
            char lang=0;
            lex.each(idx,1,[&](SV l,float,Byte){lang=l.front();});
            if((lang=='Z'&&!zh)||(lang=='J'&&!ja))continue;
            if(!start && end==raw.size() && left.empty() && right.empty())continue;
            // Read from the immediate neighbour to the outside in each direction.
            // When the preedit ends, continue into the corresponding editor side.
            auto cue=[&](bool backwards){
                Cue best;
                U node=lex.step(idx,backwards?'L':'R');
                if(!node)return best;
                auto walk=[&](SV s){
                    size_t pos=backwards?s.size():0;
                    while(node && (backwards?pos>0:pos<s.size())){
                        size_t a=pos,b=pos;
                        if(backwards){
                            do{--a;}while(a && (Byte(s[a])&192)==128);
                            pos=a;
                        }else pos=b=next(s,pos);
                        SV ch=s.substr(a,b-a);
                        if(ch==" "||ch=="'")continue;
                        node=lex.walk(node,ch);
                        if(node && lex.at(node).count){
                            lex.each(node,1,[&](SV word,float weight,Byte){best={word,weight};});
                            if(lex.at(node).count>1)best={};
                        }
                    }
                };
                walk(backwards?raw.substr(0,start):raw.substr(end));
                if(node)walk(backwards?tail(left,60):right.substr(0,60));
                return best;
            };
            auto before=cue(true),after=cue(false);
            Cue best=before.weight>after.weight?before:after;
            if(!best.weight || (before.weight==after.weight && before.word!=after.word))continue;
            auto found=std::find_if(plan.begin(),plan.end(),[&](auto& v){
                return v.begin==start && v.end==end && v.lang==lang;
            });
            // Tie the decision to this span, never to all tokens of this reading.
            // Lower weights are only allowed when a stronger local expert agrees.
            if(best.weight<6 && before.word!=after.word && found!=plan.end() && found->text!=best.word && found->gain>=3.2f)continue;
            float gain=best.weight>=8?4.45f:best.weight>=6?3.4f:2.15f;
            if(best.word.size()==3 && lang=='Z' && (start || end!=raw.size()))gain=1.85f;
            SentenceModel::Choice hit{start,end,lang,best.word,gain,true};
            if(found==plan.end())plan.push_back(hit);else *found=hit;
        }
    }
}
}
