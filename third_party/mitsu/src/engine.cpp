/**
 * [INPUT]: 共享模型、宿主候选、选词和历史。
 * [OUTPUT]: Engine 重排、学习、撤销、快照和原译码。
 * [POS]: 引擎实例串行化访问。只有译码加载扩展词库。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#include "mitsu.hpp"
#include "model.hpp"
#include "phrases.hpp"
#include "sentence.hpp"
#include "kana.hpp"
#include "usage.hpp"
#include "near.hpp"
#include "wide.hpp"
#include "adaptive.hpp"
#include "trends.hpp"
#include "rank07.hpp"
#include <mutex>
#include <sstream>
#include <map>
#include <deque>

namespace mitsu {
namespace {
constexpr unsigned WIDTH=14;
constexpr float COST=11.6f;
struct Arc {
    size_t end;
    SV text;
    float score;
    char lang;
    const char* kind;
    bool japaneseWord=false;
};
struct Path {
    string text;
    float score=0;
    char last=0;
    int mask=0,terms=0;
    bool particle=false,japaneseWord=false;
    size_t wordStart=0;
    const char* kind="exact";
};
int mask(char l){return l=='Z'?1:l=='J'?2:l=='E'?4:0;}
const char* name(int bits){return bits==1?"ZH":bits==2?"JA":bits==4?"EN":bits?"MIX":"RAW";}
void keep(std::vector<Path>& beam,Path x){
    if(beam.size()==WIDTH&&beam.back().score>=x.score)return;
    for(auto it=beam.begin();it!=beam.end();++it)if(it->text==x.text){
        if(it->score>=x.score)return;
        beam.erase(it);break;
    }
    auto it=std::upper_bound(beam.begin(),beam.end(),x.score,[](float f,const Path& y){return f>y.score;});
    beam.insert(it,std::move(x));if(beam.size()>WIDTH)beam.pop_back();
}
string normalized(SV raw){
    string r=kanaShift(lower(raw),false);
    for(SV u:{"ü","Ü","u:"}){
        size_t i=0;while((i=r.find(u,i))!=string::npos)r.replace(i++,u.size(),1,'v');
    }
    return r;
}
bool clean(SV x){return !x.empty()&&x.size()<=256&&x.find_first_of("\r\n\t\0",0,4)==SV::npos;}
using Memory=Recent<Recent<int,16>,1024>;
/** 快照校验只检测意外损坏。 */
U checksum(SV s){
    U n=2166136261u;
    for(Byte c:s)n=(n^c)*16777619u;
    return n;
}
}
struct Engine::Impl{
    Lexicon lex;
    std::map<string,std::unique_ptr<Wide>> packs;
    Model ranker;
    SentenceModel language;
    ContextModel encoder;
    std::vector<ContextModel::TokenTag> tags;
    bool routing=false;
    string semanticKey;
    ContextModel::Semantic scene;
    SentenceModel::Plan plan;
    std::mutex mu;
    Memory memory;
    struct Undo {Adaptive::Delta pref;std::optional<Memory::Delta> mem;};
    std::optional<Undo> undo;
    std::optional<PairTable> pairs;
    string directory;
    Adaptive preferences;
    Trends hot;
    Phrases phrases;
    // Prefix DP depends on input, mode and left context. Final-only candidates
    // (completions, initials, corrections and learned choices) never participate
    // in a reused intermediate prefix.
    std::vector<std::vector<Path>> dp;
    string previous,cached;
    struct Local {string context;std::vector<float> logits;};
    std::vector<Local> locals;
    Mode lastMode=Mode::Auto;
    bool lastNeural=false;
    void releaseInput(){
        previous.clear();cached.clear();prior.clear();plan.clear();dp.clear();locals.clear();tags.clear();routing=false;semanticKey.clear();scene={};
    }
    size_t prepare(SV raw,SV context,Options o,size_t n,size_t changed){
        size_t same=0;
        if(o.mode==lastMode && lastNeural==o.neural && cached==context && raw.size()==n){
            while(same<previous.size() && same<raw.size() && raw[same]==previous[same])++same;
        }
        // 'n', 'nn', doubled consonants and long romaji spellings can change
        // the previous parsing decision. Re-evaluate a conservative suffix.
        size_t frozen=std::min(changed,same>3?same-3:0);
        while(frozen && (Byte(raw[frozen])&192)==128)--frozen;
        if(o.neural && cached!=context) prior=ranker.infer(context);
        if(!o.neural)prior.clear();
        cached=context;
        lastMode=o.mode;lastNeural=o.neural;
        previous=raw.size()==n?string(raw):string();
        dp.resize(n+1);locals.resize(n+1);
        for(size_t i=frozen+1;i<=n;++i)dp[i].clear();
        if(!frozen){dp[0].clear();dp[0].push_back({});}
        return frozen;
    }
    std::vector<float> prior;
    explicit Impl(const string& base):lex(base+"/lex.bin"),ranker(base+"/rank.bin"),language(base+"/sentence.bin"),encoder(base+"/context.bin"){
        directory=base;
        if(access((base+"/pairs.bin").c_str(),F_OK)==0)pairs.emplace(base+"/pairs.bin");
    }
    /** 单纯重排不打开扩展词典。 */
    void loadPacks(){
        if(directory.empty())return;
        auto& base=directory;
        for(string file:{"zh.mlex","ja.mlex","extra.mlex"}){
            string path=base+"/"+file;
            if(access(path.c_str(),F_OK)==0)packs.emplace(path,std::make_unique<Wide>(path));
        }
        directory.clear();
    }
    // After the only edit the rest must match exactly. Follow the matching
    // suffix instead of constructing a Levenshtein row at each visited node.
    template<class F>void nearby(char index,SV s,F emit) const{
        U p=lex.step(0,index);
        for(size_t j=0;p && j<=s.size();++j){
            auto finish=[&](U branch,size_t at){
                if(!branch)return;
                U match=lex.walk(branch,s.substr(at));
                if(match && lex.at(match).count)emit(match);
            };
            if(j<s.size())finish(p,j+1); // extra key
            if(j+1<s.size() && s[j]!=s[j+1]){
                U swapped=lex.step(p,s[j+1]);
                if(swapped)finish(lex.step(swapped,s[j]),j+2);
            }
            auto n=lex.at(p);
            for(U k=n.first;k<n.first+n.children;k++){
                finish(k,j); // missing key
                if(j<s.size() && lex.at(k).label!=Byte(s[j]))finish(k,j+1);
            }
            if(j<s.size())p=lex.step(p,s[j]);
        }
    }
    // Uncommon English words need no second full prefix trie.
    template<class F>void tailWords(SV key,F emit)const{
        U node=lex.walk(lex.step(0,'E'),key);
        if(!node)return;
        std::array<U,112> todo{};
        unsigned count=1,delivered=0;todo[0]=node;
        for(unsigned k=0;k<count && delivered<6;k++){
            Node n=lex.at(todo[k]);
            if(k && n.count){emit(todo[k]);++delivered;}
            for(unsigned j=0;j<n.children && count<todo.size();j++)todo[count++]=n.first+j;
        }
    }
    // Do not reinterpret a whole registered English spelling as a switch.
    // A mixed-script boundary or a *complete* capitalized lexical span is
    // stronger evidence than an uppercase key in a partial pinyin syllable.
    bool routeInput(SV raw,SV s)const{
        if(raw.size()!=s.size() || s.size()<3)return false;
        const U base=lex.step(0,'E');
        bool letters=false,other=false,capital=false;
        for(Byte c:raw){letters|=letter(c);other|=c>=128;capital|=c>='A'&&c<='Z';}
        if(other)return letters;
        if(!capital && s.size()<14)return false;
        U w=lex.walk(base,s);
        if(w && lex.at(w).count)return false;
        if(!capital)return s.find(' ')==SV::npos;
        for(size_t i=0;i+1<raw.size();i++){
            if(raw[i]<'A'||raw[i]>'Z')continue;
            U u=lex.step(base,s[i]);
            for(size_t j=i+1;u && j<s.size();++j){
                u=lex.step(u,s[j]);bool hit=false;
                lex.each(u,6,[&](SV t,float q,Byte){if(q>=8.6f && raw.substr(i,j+1-i)==t)hit=true;});
                if(hit)return true;
            }
        }
        return false;
    }
    std::vector<Candidate> run(SV raw,SV left,Options o,SV right){
        if(hot.expiry && hot.expiry<=std::time(nullptr)){releaseInput();hot=Trends();}
        if(raw.empty()||!o.limit){releaseInput();return {};}
        if(!clean(raw)||raw.size()>128){
            releaseInput();
            return {{string(raw),"RAW","raw",0}};
        }
        o.limit=std::min(o.limit,64u);
        bool zh=o.mode==Mode::Auto||o.mode==Mode::Chinese;
        bool ja=o.mode==Mode::Auto||o.mode==Mode::Japanese;
        bool en=o.mode==Mode::Auto||o.mode==Mode::English;
        string s=normalized(raw);size_t n=s.size();
        string hira=ja?fullKana(s):"",kata=kanaShift(hira,true);
        bool ascii=std::all_of(s.begin(),s.end(),letter);
        const bool adaptive=o.neural && o.sentence && o.context;
        auto fresh=adaptive && o.mode==Mode::Auto && routeInput(raw,s)?
            encoder.tags(raw,previous,&tags):std::vector<ContextModel::TokenTag>{};
        size_t tagChange=n;
        if(!tags.empty() || !fresh.empty()){
            unsigned seen=0;
            for(auto t:fresh)if(t.confidence)seen|=1u<<t.language;
            bool route=!fresh.empty() && (!ascii || raw!=s || (seen&(seen-1)));
            if(route!=routing)tagChange=0;
            else if(route){
                size_t i=0;
                while(i<tags.size() && i<fresh.size() && tags[i]==fresh[i])++i;
                tagChange=std::min(i?i-1:0,n);
            }
            routing=route;tags=std::move(fresh);
        }
        bool longContext=adaptive && (left.size()+right.size()>=24);
        if(longContext){
            string key=string(tail(left,1024))+" "+string(right.substr(0,1023));
            if(key!=semanticKey){scene=encoder.semantic(key);semanticKey=std::move(key);}
        }else{semanticKey.clear();scene={};}
        auto current=o.neural && o.sentence?language.plan(s,left,right,zh,ja,en,
            adaptive?&encoder:nullptr,longContext?&scene:nullptr):SentenceModel::Plan{};
        if(en && o.neural && o.sentence)addUsage(lex,current,s,left,right);
        if(adaptive && o.nearby)nearPlan(lex,current,s,left,right,zh,ja);
        // A short context hit may be just one syllable inside a strong
        // dictionary word (e.g. the second syllable of a place name).
        for(auto& h:current)if(h.lang=='Z' && h.text.size()==3){
            size_t a=h.begin>12?h.begin-12:0;
            bool protectedSpan=false;
            for(;a<=h.begin && !protectedSpan;a++){
                U index=lex.step(0,'Z');
                for(size_t j=a;index && j<n && j<h.end+12;j++){
                    index=lex.step(index,s[j]);
                    if(j+1>=h.end && (a<h.begin || j+1>h.end)){
                        lex.each(index,1,[&](SV word,float q,Byte){
                            if(word.size()>3 && q>=10.f)protectedSpan=true;
                        });
                    }
                }
            }
            if(protectedSpan)h.gain*=.18f;
        }
        // New suffixes can reverse an earlier homophone. Invalidate any
        // cached partial decoding that used a different sentence plan.
        size_t changed=tagChange;
        if(current!=plan){
            // A changed choice affects only paths that include its arc.
            for(auto& v:plan)if(std::find(current.begin(),current.end(),v)==current.end())
                changed=std::min(changed,v.begin);
            for(auto& v:current)if(std::find(plan.begin(),plan.end(),v)==plan.end())
                changed=std::min(changed,v.begin);
            plan=std::move(current);
        }
        const size_t frozen=prepare(raw,o.neural?tail(left):SV{},o,n,changed);
        SV continuation;
        if(zh && o.neural && o.sentence && !left.empty() && ascii && n<=7){
            SV last=tail(left,12);
            for(size_t i=0;i<last.size() && continuation.empty();i=next(last,i)){
                if(Byte(last[i])<128)continue;
                U idx=lex.walk(lex.step(0,'W'),last.substr(i));
                if(!idx)continue;
                idx=lex.step(idx,'|');
                if(idx)lex.each(lex.walk(idx,s),1,[&](SV text,float,Byte){continuation=text;});
            }
        }
        std::deque<string> spellings;
        bool exactWord=false;
        auto tailStart=s.find_last_of(' ')+1;
        auto lastEnglish=en?lex.walk(lex.step(0,'E'),SV(s).substr(tailStart)):0;
        bool fullEnglish=lastEnglish && lex.at(lastEnglish).count;
        std::vector<Candidate> results;results.reserve(36);
        auto add=[&](SV word,float score,SV lang,SV kind){
            if(!word.empty())results.push_back({string(word),string(lang),string(kind),score});
        };
        for(size_t i=0;i<n;i++){
            auto& beam=dp[i];if(beam.empty())continue;
            if(s[i]==' '||s[i]=='\''){
                if(i+1>frozen)for(auto p:beam)keep(dp[i+1],std::move(p));
                continue;
            }
            std::vector<Arc> arcs;
            auto& local=locals[i];
            bool inferred=false;
            auto bonus=[&](Byte tag){
                if(!o.neural||tag==255)return 0.f;
                if(i&&!inferred){
                    string ctx=string(tail(left))+beam.front().text;
                    if(ctx!=local.context || local.logits.empty()){
                        local.context=std::move(ctx);
                        local.logits=ranker.infer(local.context);
                    }
                    inferred=true;
                }
                const auto& v=i?local.logits:prior;
                return tag>=v.size()?0.f:std::clamp((v[tag]-2.3f)*.62f,0.f,i?1.05f:3.5f);
            };
            auto gather=[&](U idx,size_t end,char lang,float adjust,const char* kind,const Wide* pack=nullptr){
                if(!idx || end<=frozen)return;
                const bool direct=i==0&&end==n;
                const bool exact=SV(kind)=="exact";
                auto orig=raw.size()==s.size()?raw.substr(i,end-i):SV{};
                float route=0;
                if(routing && exact && !direct){
                    unsigned expected=lang=='Z'?0:lang=='J'?1:2;
                    float weight=0;
                    for(size_t j=i;j<end;j++){
                        auto t=tags[j];if(!t.confidence)continue;
                        // A lone syllable such as "wo" may fit both readings.
                        // Require a contiguous run before shifting ZH versus JA.
                        if(t.language<2 && expected<2 &&
                           (!j || tags[j-1].language!=t.language) &&
                           (j+1==n || tags[j+1].language!=t.language))continue;
                        if(t.language==expected)weight+=.16f*t.confidence;
                        else weight-=(t.language==2 || expected==2?.60f:.22f)*t.confidence;
                    }
                    route=std::clamp(weight,-2.65f,.8f);
                }
                auto hit=[&](SV text,float q,Byte tag){
                    if(pack && !direct && (end-i<4 || q<7.5f))return;
                    if(!direct && q<4.8f)return;
                    if(lang=='E' && !direct && q<8.6f && !((i==0||s[i-1]==' ')&&(end==n||s[end]==' ')))return;
                    float shortScore=bonus(tag),extra=0;
                    bool localSense=false;
                    if(exact||SV(kind)=="homophone"){
                        for(auto& item:plan)if(item.begin==i && item.end==end && item.lang==lang){
                            localSense=item.local;
                            if(item.text==text)extra=item.gain;
                            else if(item.gain>1.1f && (item.local||end<n||!right.empty()))shortScore*=.15f;
                        }
                    }
                    // Senses may be present in the lexicon but absent from
                    // the smaller masked LM vocabulary. Score direct matches
                    // here as well, taking the maximum to avoid double counting.
                    if(direct && exact && !localSense && scene.used && lang!='E' && (scene.used>=2 || semanticKey.size()>=85)){
                        float evidence=encoder.support(scene,text);
                        if(evidence>1.8f)extra=std::max(extra,evidence+.55f);
                    }
                    float score=q+adjust+shortScore+extra+route;
                    if(direct && lang=='Z' && exact && text==continuation)score+=1.65f;
                    // An adjacent cue can refer to the second part of a lexical
                    // unit, such as 回酒店. Do not reward only the split path.
                    if(lang=='Z' && exact && text.size()>=9 && !extra){
                        for(auto& item:plan)if(item.lang=='Z' && item.local && item.begin>i && item.end==end &&
                            item.text.size()>=6 && text.ends_with(item.text))score+=std::min(2.6f,item.gain*.65f);
                    }
                    if(lang=='E' && SV(kind)=="homophone" && extra>1.f)score+=.55f;
                    if(lang=='E' && !orig.empty() && orig.front()>='A' && orig.front()<='Z'){
                        if(exact && orig==text){
                            score+=direct?2.95f:2.20f;
                            // Exact capitalized product/spelling inside a run
                            // can be stronger evidence than a predicted script.
                            if(!direct && orig.size()>=3 && q>=9.7f && route<0)score+=.95f-route;
                            // A registered mixed-case name must also stay
                            // intact in the middle of a multilingual sentence.
                            if(!direct)for(size_t k=1;k<text.size();k++)
                                if(text[k-1]>='a'&&text[k-1]<='z'&&text[k]>='A'&&text[k]<='Z'){
                                    score+=1.45f;break;
                                }
                        }
                        if(exact && orig!=text && text==SV(s).substr(i,end-i)){
                            spellings.emplace_back(orig);
                            text=spellings.back();
                            score+=.7f;
                        }
                        if(!exact && SV(kind)=="completion")score+=text[0]==orig[0]?1.f:.15f;
                    }
                    if(lang=='E' && exact && text.size()<=3 && orig!=text &&
                       text[0]>='A' && text[0]<='Z' && !direct)score-=1.35f;
                    if(direct && lang=='E' && zh && orig.size()==2 && orig==s &&
                       SV(kind)=="completion" && text[0]>='A' && text[0]<='Z')score-=1.45f;
                    if(direct && lang=='Z' && SV(kind)=="completion" && text.size()>=12)
                        score+=.52f;
                    if(direct){
                        add(text,score,name(mask(lang)),kind);
                        if(exact && q>=9.f)exactWord=true;
                        // A full input candidate is already complete; no extension needed.
                        return;
                    }
                    if(lang=='J' && end-i==1)score-=.65f;
                    // Japanese を normally attaches to a preceding object.
                    if(!i && lang=='J' && zh && text=="を" && left.empty())score-=1.55f;
                    bool jpWord=lang=='J' && exact && routing && q>=9.9f && end-i>=6 && text.size()>=6;
                    if(jpWord){
                        unsigned evidence=0;
                        for(size_t k=i;k<end;k++)if(tags[k].language==1)evidence+=tags[k].confidence;
                        jpWord=evidence>=4;
                    }
                    arcs.push_back({end,text,score,lang,kind,jpWord});
                };
                if(pack)pack->each(idx,direct?64u:3u,hit);
                else lex.each(idx,direct?std::max(80u,o.limit):8u,hit);
            };
            auto lookup=[&](char lang,char code,float cost){
                U idx=lex.step(0,code);
                for(size_t j=i;idx && j<n;j++){
                    // In a segmented pinyin word, e.g. tui fang, a space
                    // separates syllables and need not terminate the word.
                    if(lang=='Z' && j>i && s[j]==' ' && j+1<n && letter(s[j+1]))continue;
                    if(!letter(s[j]) && s[j]!='\'')break;
                    idx=lex.step(idx,s[j]);
                    if(idx)gather(idx,j+1,lang,cost,"exact");
                }
            };
            hot.matches(s,i,frozen,o.complete,[&](size_t j,char lang,SV text,float q,bool prefix){
                if(lang=='Z'?!zh:lang=='J'?!ja:!en)return;
                if(!i&&j==n){
                    if(!prefix&&j<5)q-=1.f;
                    add(text,q,name(mask(lang)),prefix?"completion":"trend");
                    if(!prefix)exactWord=true;
                }else if(!prefix&&j-i>=5)arcs.push_back({j,text,q-.32f,lang,"trend"});
            });
            for(auto& entry:packs){
                const auto& dict=*entry.second;
                if(dict.lang=='Z'?!zh:dict.lang=='J'?!ja:!en)continue;
                dict.matches(s,i,frozen,[&](U id,size_t j,char lang){
                    bool direct=!i&&j==n;
                    float cost=direct?0.f:(lang=='J'?-1.0f:-.55f);
                    if(o.mode==Mode::Auto && j-i<=4)cost-=.85f;
                    gather(id,j,lang,cost,"exact",&dict);
                });
            }
            if(zh)lookup('Z','Z',0);
            if(ja)lookup('J','T',0);
            if(en)lookup('E','E',o.mode==Mode::English?.65f:0);
            SV rest=SV(s).substr(i);
            auto key=[&](char c){return lex.walk(lex.step(0,c),rest);};
            if(en && (!i || s[i-1]==' ') && !plan.empty() && !(i==0&&ascii)){
                U idx=lex.step(0,'H');
                for(size_t j=i;idx && j<n && letter(s[j]);++j){
                    idx=lex.step(idx,s[j]);
                    if(!idx || (j+1<n && s[j+1]!=' '))continue;
                    for(auto& x:plan)if(x.lang=='E'&&x.begin==i&&x.end==j+1&&x.gain>1.0f){
                        gather(idx,j+1,'E',o.mode==Mode::English?.65f:0.f,"homophone");
                        break;
                    }
                }
            }
            if(!i&&ascii){
                if(zh&&n>=2)gather(key('A'),n,'Z',-.1f,"initials");
                if(en)gather(key('H'),n,'E',o.mode==Mode::English?.65f:0,"homophone");
            }
            if(o.complete && letter(s[i]) && (rest.size()>=2 || (i && beam.front().last=='E'))){
                if(zh)gather(key('z'),n,'Z',i?-1.1f:-1.35f,"completion");
                if(en && (!fullEnglish || rest.size()>=2 || i==0 || s[i-1]==' ')){
                    U idx=key('e');
                    if(idx)gather(idx,n,'E',o.mode==Mode::English?-.45f:-1.4f,"completion");
                    if(!i && rest.size()>=3 && ascii && (!idx || lex.at(idx).count<4))
                        tailWords(rest,[&](U id){gather(id,n,'E',-1.9f,"completion");});
                }
                if(ja)gather(key('r'),n,'J',-1.55f,"completion");
            }
            if(ja){
                U idx=lex.step(0,'J');
                for(size_t j=i;idx&&j<n;){
                    auto a=syllable(s,j);if(a.text.empty())break;
                    j=a.end;idx=lex.walk(idx,a.text);
                    if(idx)gather(idx,j,'J',0,"exact");
                    if(j==n && o.complete && j-i>=2){
                        string reading=fullKana(rest);
                        if(!reading.empty())gather(lex.walk(lex.step(0,'j'),reading),n,'J',-1.7f,"completion");
                    }
                }
            }
            if(Byte(s[i])>=128 || (!letter(s[i])&&s[i]!='-')){
                auto j=next(s,i);
                SV part=SV(s).substr(i,j-i);
                bool kana=part>="ぁ"&&part<="ゖ";
                if(j>frozen&&(!kana||ja))arcs.push_back({j,part,kana?7.2f:11.4f,kana?'J':'L',"literal"});
            }
            // A bounded lattice, with distinct text paths retained at each byte boundary.
            for(auto& arc:arcs)for(auto& p:beam){
                float score=p.score+arc.score-(p.terms?COST:0);
                if(p.last=='E' && arc.lang=='E'){
                    score+=.85f;
                    // Do not invent an embedded space when the capitalized spelling
                    // already has a lexicon entry (PayPay, YouTube, ...).
                    if(i && p.wordStart<i && raw.size()==n && raw[i]>='A' && raw[i]<='Z' &&
                       s[i-1]!=' ' && arc.end-p.wordStart<=32){
                        U full=lex.walk(lex.step(0,'E'),SV(s).substr(p.wordStart,arc.end-p.wordStart));
                        if(full)lex.each(full,4,[&](SV w,float,Byte){
                            if(w==raw.substr(p.wordStart,arc.end-p.wordStart))score-=3.2f;
                        });
                    }
                }
                // Prefer complete words over a chain of isolated syllables.
                if(p.last=='Z' && arc.lang=='Z'){
                    if(p.text.ends_with("点") && (arc.text=="半"||arc.text=="前"||arc.text=="后"||
                        arc.text=="钟"||arc.text=="整"))score+=1.45f;
                    if(arc.text.size()==3)score-=.22f;
                    if((p.text.ends_with("在")||p.text.ends_with("去")||p.text.ends_with("到")) &&
                       (arc.text.ends_with("室见")||arc.text.ends_with("站见")||arc.text.ends_with("厅见")||
                        arc.text.ends_with("口见")||arc.text.ends_with("楼见")))score+=2.25f;
                    if(p.terms==1 && p.text.size()==3)score-=.12f;
                    // Sentence-final particles rarely occur in the middle of a phrase.
                    if(p.text.ends_with("吗")||p.text.ends_with("吧")||p.text.ends_with("呢"))
                        score-=1.15f;
                }
                // Competing Japanese splits can put two case particles
                // together. A noun spelling ending in kana is not a particle.
                if(p.last=='J' && arc.lang=='J' && p.particle &&
                   (arc.text=="を" || arc.text=="が" || arc.text=="に"))score-=3.5f;
                if(p.last && p.last!=arc.lang&&p.last!='L'&&arc.lang!='L'){
                    score-=1.6f;
                    // A long recognised Japanese word with supporting neural
                    // labels need not pay a second large boundary cost when
                    // embedded between two pinyin segments.
                    if((p.last=='J'||arc.lang=='J')&&(p.last=='Z'||arc.lang=='Z') &&
                       !(arc.japaneseWord || p.japaneseWord))score-=1.7f;
                    if(p.last=='Z' && (p.text.ends_with("吧") || p.text.ends_with("呢") ||
                       p.text.ends_with("吗")))score-=1.1f;
                }
                auto& target=dp[arc.end];
                if(target.size()==WIDTH&&target.back().score>=score)continue;
                Path x=p;
                if((p.last=='E'&&arc.lang=='E') ||
                   (p.terms && i && s[i-1]==' ' && (p.last=='E' || arc.lang=='E')))x.text+=' ';
                x.wordStart=i;
                x.japaneseWord=arc.japaneseWord;
                x.particle=arc.lang=='J' && (arc.text=="に"||arc.text=="を"||arc.text=="が");
                x.text+=arc.text;x.score=score;x.last=arc.lang;x.mask|=mask(arc.lang);
                x.kind=x.terms && SV(arc.kind)=="exact"?"sequence":arc.kind;++x.terms;
                keep(target,std::move(x));
            }
        }
        if(!exactWord && o.correct && ascii && n>=4 && n<=16){
            auto correct=[&](U id,SV lang,float penalty){
                lex.each(id,4,[&](SV word,float q,Byte tag){
                    float extra=o.neural && tag<prior.size()?std::clamp((prior[tag]-2.3f)*.62f,0.f,3.5f):0.f;
                    add(word,q-penalty+extra,lang,"correction");
                });
            };
            if(zh)nearby('B',s,[&](U id){correct(id,"ZH",2.65f);});
            if(en)nearby('F',s,[&](U id){correct(id,"EN",o.mode==Mode::English?1.45f:2.55f);});
        }
        int strong=0;
        for(auto& r:results)if(r.kind=="exact"&&r.score>=9.f)
            strong|=r.language=="JA"?2:r.language=="ZH"?1:4;
        for(auto& p:dp[n])if(p.terms){
            // Suppress spurious crossings such as は他是 when a whole-word path exists.
            if(p.terms>1 && strong && ((p.mask&3)==3 || !(p.mask&strong)))continue;
            if(strong && p.terms>1 && n<=3 && ascii && p.mask==1)continue;
            if(strong && p.terms>1 && p.score<5.0f)continue;
            add(p.text,p.score,name(p.mask),p.kind);
        }
        if(!hira.empty()){
            // Kana is always available, but its fixed fallback should not outrank long
            // sequences solely because token transition costs accumulate.
            float kanaScore=6.15f-std::max(0,int(hira.size()/3)-7)*.54f;
            if(o.mode==Mode::Japanese && !(strong&2) && !std::any_of(dp[n].begin(),dp[n].end(),
               [](auto& p){return p.mask==2 && (p.terms>=2 || p.score>5.f) && SV(p.kind)!="completion";}))kanaScore=9.25f;
            add(hira,kanaScore,"JA","kana");add(kata,kanaScore-.18f,"JA","kana");
        }
        add(raw,-50,"RAW","raw");
        if(o.personal){
            if(auto row=memory.lookup(s))row->ordered([&](auto& word,int count){
                float gain=std::min(4.f,1.45f*std::log1p(float(count)));
                bool matched=false;
                for(auto& r:results)if(r.text==word){
                    if(r.kind=="raw")r.score=8.7f;
                    r.score+=gain;matched=true;
                }
                if(!matched&&o.mode==Mode::Auto)add(word,8.9f+gain,"USER","learned");
            });
            preferences.gains(encoder,s,left,right,[&](auto& word,float delta,bool){
                for(auto& item:results)if(item.text==word && item.kind!="raw")item.score+=delta;
            });
        }
        std::stable_sort(results.begin(),results.end(),[](const auto& a,const auto& b){return a.score>b.score;});
        std::vector<Candidate> out;out.reserve(o.limit);
        for(auto& r:results){
            if(std::none_of(out.begin(),out.end(),[&](auto& a){return a.text==r.text;}))out.push_back(r);
            if(out.size()>=o.limit)break;
        }
        // Preserve access to kana and the original spelling without replacing the top candidate.
        auto reserve=[&](SV word,size_t pos){
            if(word.empty()||pos>=out.size())return;
            auto it=std::find_if(out.begin(),out.end(),[&](auto& r){return r.text==word;});
            if(it!=out.end()&&size_t(it-out.begin())<=pos)return;
            auto r=std::find_if(results.begin(),results.end(),[&](auto& a){return a.text==word;});
            if(r==results.end())return;
            if(it!=out.end())out.erase(it);
            else if(word==raw)out.pop_back();
            else {
                auto drop=out.end()-1;
                if(drop->text==raw)--drop;
                out.erase(drop);
            }
            out.insert(out.begin()+pos,*r);
        };
        
        if(o.complete && out.size()>=7 && !strong){
            // Prefer an extension of the first candidate when the last syllable is
            // ambiguous. Keep the first complete interpretation selectable.
            auto longer=std::find_if(results.begin(),results.end(),[&](const Candidate& r){
                return r.kind=="completion" && r.score>4.5f &&
                       r.text.size()>out.front().text.size() && r.text.starts_with(out.front().text);
            });
            if(longer!=results.end())reserve(longer->text,3);
        }
        if(out.size()>=4)reserve(raw,out.size()-1);
        if(out.size()>=3)reserve(hira,std::min<size_t>(4,out.size()-2));
        if(out.size()>=5)reserve(kata,std::min<size_t>(6,out.size()-2));
        if(o.segments && raw.size()==n && n>=4 && o.limit>1 && !out.empty()){
            const bool stranded=out.front().kind=="raw" || out.front().kind=="correction";
            // Reuse the exact paths already present at each boundary. No
            // recursive suggest call and no rescoring of arbitrary prefixes.
            const Path* best=nullptr;
            size_t end=0;
            float quality=-1e6f;
            for(size_t j=2;j<n;j++){
                if(dp[j].empty() || (Byte(raw[j])&192)==128 || s[j-1]==' ' || s[j-1]=='\'')continue;
                auto& p=dp[j].front();
                if(!p.mask || p.text.empty() || (p.mask==4 && !stranded))continue;
                if(SV(p.kind)!="sequence" && SV(p.kind)!="exact")continue;
                if(p.score<(stranded?4.0f:8.8f))continue;
                if(std::any_of(out.begin(),out.end(),[&](auto& x){return p.text==x.text;}))continue;
                if(!stranded && (j<3 || p.text.size()<6 || !out.front().text.starts_with(p.text)))continue;
                float score=p.score+.42f*j;
                if(score>quality){quality=score;best=&p;end=j;}
            }
            if(best && (out.size()<o.limit || o.limit>=6)){
                if(out.size()==o.limit){
                    auto drop=std::find_if(out.rbegin(),out.rend(),[](auto& x){return x.kind!="raw" && x.kind!="kana";});
                    if(drop!=out.rend() && &*drop!=&out.front())out.erase(std::prev(drop.base()));
                }
                if(out.size()<o.limit){
                    auto pos=std::min<size_t>(stranded?1:3,out.size());
                    out.insert(out.begin()+pos,{best->text,name(best->mask),"segment",best->score,codePoints(raw.substr(0,end))});
                }
            }
        }
        return out;
    }
};
Engine::Engine(const string& dir):p(std::make_unique<Impl>(dir)){}
Engine::~Engine()=default;
std::vector<Candidate> Engine::suggest(SV raw,SV left,Options o,SV right){
    std::lock_guard lock(p->mu);p->loadPacks();return p->run(raw,left,o,right);
}
std::vector<float> Engine::logits(SV left)const{return p->ranker.infer(left);}
unsigned Engine::replaceTrends(SV snapshot){
    Trends batch(snapshot);
    std::lock_guard lock(p->mu);
    if(batch.issue && batch.issue<p->hot.issue)throw std::invalid_argument("older trend list");
    p->releaseInput();p->hot=std::move(batch);return p->hot.count;
}
void Engine::loadDictionary(const string& path){
    auto wide=std::make_unique<Wide>(path);
    wide->validate();
    std::lock_guard lock(p->mu);
    p->loadPacks();
    if(!p->packs.count(path)&&p->packs.size()>=12)throw std::invalid_argument("too many dictionaries");
    p->releaseInput();
    p->packs[path]=std::move(wide);
}
std::vector<unsigned> Engine::rerank(SV raw,const std::vector<string>& words,SV left,SV right,bool personal){
    std::vector<unsigned> out;
    for(auto a:rerankScored(raw,words,left,right,personal))out.push_back(a.index);
    return out;
}
std::vector<RankScore> Engine::rerankScored(SV raw,const std::vector<string>& words,SV left,SV right,bool personal){
    if(words.size()>64||!clean(raw)||raw.size()>128)throw std::invalid_argument("invalid ranking query");
    std::lock_guard lock(p->mu);
    return rankHost(*p,normalized(raw),words,left,right,personal);
}
bool Engine::undoLastSelection(){
    std::lock_guard lock(p->mu);
    if(!p->undo)return false;
    auto& u=*p->undo;
    p->preferences.undo(std::move(u.pref));
    if(u.mem)p->memory.undo(std::move(*u.mem));
    p->undo.reset();return true;
}
void Engine::trainSelection(SV raw,SV chosen,SV competitor,SV left,SV right,bool prediction){
    auto safe=[](SV s){return clean(s)&&s.find_first_of("0123456789@:/\\")==SV::npos;};
    if(!safe(chosen)||(!prediction&&(!safe(raw)||raw.size()>128||raw.starts_with("~"))))return;
    std::lock_guard lock(p->mu);
    auto key=prediction?string("~prediction"):normalized(raw);
    if(chosen==competitor)return;
    p->undo.emplace(Impl::Undo{p->preferences.checkpoint(key),{}});
    if(!prediction)p->undo->mem=p->memory.checkpoint(key);
    p->preferences.train(p->encoder,key,string(chosen),safe(competitor)?string(competitor):"",left,right);
    if(prediction)return;
    // Retain the selected form even when it disappears from a downloaded list.
    auto& count=p->memory.touch(key).touch(string(chosen));
    if(!count)count=1;
}
void Engine::learn(SV raw,SV chosen){
    if(!clean(raw)||!clean(chosen)||raw.size()>128)return;
    std::lock_guard lock(p->mu);
    p->undo.reset();
    auto& count=p->memory.touch(normalized(raw)).touch(string(chosen));
    count=std::min(100,count+1);
}
void Engine::rememberSentence(SV text,SV keys){
    std::lock_guard lock(p->mu);p->phrases.remember(text,keys);
}
std::vector<Candidate> Engine::predict(SV left,SV keys,SV right,unsigned limit,Mode mode,bool context)const{
    std::lock_guard lock(p->mu);
    if(!limit)return {};
    auto out=p->phrases.predict(left,keys,right,10,mode,context?&p->encoder:nullptr);
    p->preferences.gains(p->encoder,"~prediction",left,right,[&](auto& w,float gain,bool){
        for(auto& item:out)if(item.text==w)item.score+=gain;
    });
    std::stable_sort(out.begin(),out.end(),[](auto& a,auto& b){return a.score>b.score;});
    if(out.size()>limit)out.resize(limit);
    return out;
}
void Engine::resetInput(){std::lock_guard lock(p->mu);p->releaseInput();}
bool Engine::forgetSentence(SV text){
    std::lock_guard lock(p->mu);
    p->undo.reset();
    bool removed=p->phrases.erase(text);
    if(!text.empty())removed|=p->preferences.erase(text);
    if(!clean(text))return removed;
    // A confirmed full sentence may also have been an explicit choice.
    string chosen(text);
    p->memory.removeIf([&](auto&,auto& words){
        removed|=words.erase(chosen);return words.empty();
    });
    return removed;
}
void Engine::forget(){std::lock_guard lock(p->mu);p->undo.reset();p->memory={};p->preferences={};p->phrases={};p->releaseInput();}
string Engine::snapshot()const{
    std::lock_guard lock(p->mu);std::ostringstream out;
    out.imbue(std::locale::classic());
    p->memory.ordered([&](auto& key,auto& words){
        words.ordered([&](auto& word,int count){out<<key<<'\t'<<word<<'\t'<<count<<'\n';});
    });
    p->phrases.write(out);p->preferences.write(out);
    auto body=out.str();
    if(!p->preferences.empty())return "@mitsu7\t"+std::to_string(checksum(body))+"\n"+body;
    return body;
}
void Engine::restore(SV data){
    if(data.size()>8*1024*1024)throw std::invalid_argument("snapshot too large");
    if(!validProfileText(data))throw std::invalid_argument("invalid profile encoding");
    if(!data.empty()&&!data.ends_with('\n'))throw std::invalid_argument("truncated profile");
    if(data.starts_with("@mitsu7\t")){
        auto end=data.find('\n');auto body=data.substr(end+1);
        if(data.substr(8,end-8)!=std::to_string(checksum(body)))throw std::invalid_argument("bad checksum");
        data=body;
    }
    Memory m;Phrases phrases;Adaptive preferences;
    std::istringstream in{string(data)};string line;
    while(std::getline(in,line)){
        auto a=line.find('\t'),b=line.rfind('\t');
        if(line.starts_with("@rank1\t")&&std::count(line.begin(),line.end(),'\t')==3){
            auto k=line.find('\t',a+1);
            auto key=line.substr(a+1,k-a-1),word=line.substr(k+1,b-k-1);
            if(!clean(key)||key.size()>128||!clean(word))throw std::invalid_argument("invalid ranking row");
            preferences.load(key,word,line.substr(b+1));
            continue;
        }
        if(line.starts_with("@phrase\t") && std::count(line.begin(),line.end(),'\t')==3){
            auto k=line.find('\t',a+1);
            auto num=line.substr(b+1);
            if(num.empty() || num.size()>3 || num.find_first_not_of("0123456789")!=string::npos)
                throw std::invalid_argument("invalid phrase count");
            phrases.load(line.substr(a+1,k-a-1),line.substr(k+1,b-k-1),std::stoul(num));
            continue;
        }
        if(a==b||a>128)throw std::invalid_argument("bad snapshot");
        auto key=line.substr(0,a),word=line.substr(a+1,b-a-1),num=line.substr(b+1);
        if(!clean(key)||!clean(word)||num.empty()||num.size()>3||num.find_first_not_of("0123456789")!=string::npos)
            throw std::invalid_argument("bad entry");
        auto count=std::stoi(num);
        if(!count||count>100||(m.full()&&!m.has(key)))throw std::invalid_argument("invalid memory");
        auto& row=m.touch(key);
        if(row.full()||row.has(word))throw std::invalid_argument("duplicate or full");
        row.touch(word)=count;
    }
    std::lock_guard lock(p->mu);p->undo.reset();p->memory=std::move(m);p->preferences=std::move(preferences);p->phrases=std::move(phrases);
}
}
