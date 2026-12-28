#pragma once
#include "core.hpp"
#include "context.hpp"
#include <map>
#include <tuple>

namespace mitsu {
// MSL2. A masked-word language model. The same weights are shared by the
// three languages. Runtime normalizes over the lexical confusion set only.
class SentenceModel {
public:
    static constexpr int Heads=4, Key=8, Dim=16, Side=16, Time=Side*2;
    static constexpr int Q=Heads*Key,W=Heads*Dim;
    using Context=std::array<unsigned,Time>;
    struct Choice {
        size_t begin,end;
        char lang;
        SV text;
        float gain;
        bool local=false;
        bool operator==(const Choice&)const=default;
    };
    using Plan=std::vector<Choice>;
private:
    Mapping file;
    std::vector<SV> vocab;
    std::vector<SV> surface;
    std::vector<std::vector<unsigned>> sets;
    // Compact sorted arcs, owned here. All surface strings point into mmap.
    struct Node {
        std::vector<std::pair<Byte,U>> edges;
        U id=0;
    };
    struct Token { size_t begin,end;U id; };
    struct Trie {
        std::vector<Node> nodes{1};
        void put(SV key,U id){
            U i=0;
            for(Byte b:key){
                auto& edges=nodes[i].edges;
                if(edges.empty()||edges.back().first!=b){
                    U to=nodes.size();
                    edges.emplace_back(b,to);nodes.emplace_back();i=to;
                }else i=edges.back().second;
            }
            nodes[i].id=id;
        }
        U step(U node,Byte b)const{
            const auto& a=nodes[node].edges;
            auto it=std::lower_bound(a.begin(),a.end(),b,[](auto& x,Byte c){return x.first<c;});
            return it!=a.end()&&it->first==b?it->second:0;
        }
        // Maximal coverage over phonetic aliases and visible surface forms.
        std::vector<Token> parse(SV text,const std::vector<std::vector<unsigned>>& sets,bool english)const{
            struct Cell {int cost=1000000;size_t parent=0;U id=0;};
            std::vector<Cell> chart(text.size()+1);
            chart[0].cost=0;
            for(size_t i=0;i<text.size();i=next(text,i)){
                size_t after=next(text,i);
                int skip=chart[i].cost+((text[i]==' '||text[i]=='\'')?0:18);
                if(skip<chart[after].cost)chart[after]={skip,i,0};
                U node=0;
                for(size_t j=i;j<text.size();j++){
                    node=step(node,Byte(text[j]));
                    if(!node)break;
                    U id=nodes[node].id;
                    if(!id)continue;
                    int cost=chart[i].cost+(sets[id].empty()?3:1);
                    // Avoid isolating a small English homophone inside a word.
                    if(english && ((i&&letter(text[i-1])) ||
                       (j+1<text.size()&&letter(text[j+1]))))continue;
                    if(cost<chart[j+1].cost)chart[j+1]={cost,i,id};
                }
            }
            std::vector<Token> r;
            for(size_t p=text.size();p;){
                auto& x=chart[p];
                if(x.id)r.push_back({x.parent,p,x.id});
                p=x.parent;
            }
            std::reverse(r.begin(),r.end());
            return r;
        }
    };
    Trie tries[3];
    struct Trigger { SV text;Byte language; };
    std::array<std::vector<Trigger>,256> triggers;
    unsigned possible(SV raw)const{
        unsigned bits=0;
        for(size_t i=0;i<raw.size();++i){
            for(auto& [match,lang]:triggers[Byte(raw[i])]){
                if((bits&(1u<<lang)) || !raw.substr(i).starts_with(match))continue;
                size_t end=i+match.size();
                if(lang==2 && ((i && letter(raw[i-1])) || (end<raw.size() && letter(raw[end]))))continue;
                bits|=1u<<lang;
            }
        }
        return bits;
    }
    struct Cue { U key; Byte target,strength; };
    std::vector<std::vector<Cue>> cues;
    // Sparse directional co-occurrence support for ambiguous units. Scores
    // are marginalized from the training templates, and bounded per form.
    void collocations(U z,const Context& x,std::vector<float>& pred)const{
        auto& v=cues[z];
        if(v.empty())return;
        float evidence[32]{};
        for(int side=0;side<2;++side)for(int dist=0;dist<3;++dist){
            auto id=x[side*Side+dist];if(!id)break;
            U key=id+side*65536;
            auto it=std::lower_bound(v.begin(),v.end(),key,[](auto& a,U k){return a.key<k;});
            if(it!=v.end() && it->key==key){
                float value=it->strength*(1.f/255)/(1.f+dist*.45f);
                evidence[it->target]+=value;
            }
        }
        for(size_t j=0;j<pred.size();j++)pred[j]+=std::min(4.f,3.7f*evidence[j]);
    }
    struct Tensor{
        const int8_t* ptr=nullptr;float scale=0;
        float operator[](size_t i)const{return ptr[i]*scale;}
        void get(SV& buf,size_t n){
            scale=read<float>(buf,0);
            if(!std::isfinite(scale)||scale<=0||scale>2||buf.size()-4<n)throw std::runtime_error("sentence tensor");
            ptr=reinterpret_cast<const int8_t*>(buf.data()+4);buf.remove_prefix(n+4);
        }
    } E,query,pos,A,b,F,c,O;
public:
    explicit SentenceModel(const string& path):file(path){
        SV buf=file.view();
        if(buf.substr(0,4)!="MSL2")throw std::runtime_error("sentence version");
        buf.remove_prefix(4);
        auto word=[&](){auto n=read<uint16_t>(buf,0);buf.remove_prefix(2);return n;};
        auto field=[&](){auto n=word();if(!n||n>buf.size())throw std::runtime_error("sentence field");
            auto s=buf.substr(0,n);buf.remove_prefix(n);return s;};
        U n=word(),v=word(),g=word();
        if(!n||!v||g>n)throw std::runtime_error("sentence shape");
        for(U i=0;i<v;i++)vocab.push_back(field());
        std::vector<std::tuple<SV,U,Byte>> aliases;
        for(auto& trie:tries){
            U count=word();
            for(U i=0;i<count;i++){
                auto alias=field();U id=word();
                if(!id||id>=n)throw std::runtime_error("sentence alias");
                trie.put(alias,id);
                aliases.emplace_back(alias,id,Byte(&trie-tries));
            }
        }
        sets.resize(n);
        for(U i=0;i<g;i++){
            U z=word(),m=word();
            if(!z||z>=n||m<2||m>32)throw std::runtime_error("sentence set");
            while(m--){
                U j=word();
                if(j>=v)throw std::runtime_error("sentence target");
                sets[z].push_back(j);
            }
        }
        surface.resize(n);
        for(auto [word,id,lang]:aliases){
            if(!sets[id].empty()){
                triggers[Byte(word[0])].push_back({word,lang});
            }else if(lang==2 || Byte(word.front())>=128){
                // Unambiguous readings only. Prefer a surface spelling over
                // kana when both exist for the same Japanese input.
                if(surface[id].empty() || (word>="一" && word<="鿿"))surface[id]=word;
            }
        }
        E.get(buf,n*(Q+W));query.get(buf,n*Q);pos.get(buf,Time*Heads);
        A.get(buf,W*W);b.get(buf,W);F.get(buf,W*W);c.get(buf,W);O.get(buf,v*W);
        U pairs=read<U>(buf,0);buf.remove_prefix(4);
        if(buf.size()!=size_t(pairs)*8)throw std::runtime_error("bad pair block");
        cues.resize(n);
        for(U i=0;i<pairs;++i){
            U z=word(),key=read<U>(buf,0);buf.remove_prefix(4);
            Byte target=Byte(buf[0]),strength=Byte(buf[1]);buf.remove_prefix(2);
            if(z>=n || target>=sets[z].size() || key>=131072 || (key&65535)>=n ||
               (!cues[z].empty() && cues[z].back().key>=key))
                throw std::runtime_error("bad pair index");
            cues[z].push_back({key,target,strength});
        }
    }
    std::vector<float> logits(U id,const Context& x)const{
        if(id>=sets.size())throw std::invalid_argument("bad mask");
        std::array<float,W> pool{},h{},h2{};
        for(int j=0;j<Heads;j++){
            float weights[Time]={};
            float maximum=-1e20f;
            for(int t=0;t<Time;t++)if(x[t]){
                if(x[t]>=sets.size())throw std::invalid_argument("bad token");
                int dot=0;
                for(int k=0;k<Key;k++)dot+=E.ptr[x[t]*(Q+W)+j*Key+k]*query.ptr[id*Q+j*Key+k];
                weights[t]=dot*(E.scale*query.scale)+pos[t*Heads+j];
                maximum=std::max(maximum,weights[t]);
            }
            float sum=0;
            for(int t=0;t<Time;t++)if(x[t]){
                weights[t]=std::exp(weights[t]-maximum);sum+=weights[t];
            }
            if(!sum)continue;
            for(int t=0;t<Time;t++)if(x[t]){
                auto p=E.ptr+x[t]*(Q+W)+Q+j*Dim;
                float v=weights[t]*E.scale/sum;
                for(int k=0;k<Dim;k++)pool[j*Dim+k]+=v*p[k];
            }
        }
        auto layer=[](const auto& in,auto& out,const Tensor& matrix,const Tensor& bias){
            for(int i=0;i<W;i++){
                float v=in[i]*matrix.scale;
                for(int j=0;j<W;j++)out[j]+=v*matrix.ptr[i*W+j];
            }
            for(int j=0;j<W;j++)out[j]=std::tanh(out[j]+bias[j])+in[j];
        };
        layer(pool,h,A,b);layer(h,h2,F,c);
        std::vector<float> scores;
        for(U k:sets[id]){
            float s=0;
            for(int j=0;j<W;j++)s+=O[k*W+j]*h2[j];
            scores.push_back(s);
        }
        return scores;
    }
    Plan plan(SV raw,SV left,SV right,bool zh,bool ja,bool en,const ContextModel* encoder=nullptr,const ContextModel::Semantic* scene=nullptr)const{
        Plan result;
        unsigned active=possible(raw) & (unsigned(zh)+2u*ja+4u*en);
        if(!active)return result;
        string prefix=lower(tail(left)),suffix=lower(right.substr(0,160));

        for(int lang=0;lang<3;lang++)if(active&(1u<<lang)){
            auto parse=[&](SV s){return tries[lang].parse(s,sets,lang==2);};
            auto seq=parse(raw);
            if(std::none_of(seq.begin(),seq.end(),[&](auto& t){return !sets[t.id].empty();}))continue;
            auto l=parse(prefix),r=parse(suffix);
            ContextModel::Semantic internal;
            // Exclude every masked word so it cannot reinforce its own sense.
            // This lets *later*, not-yet-committed words change an earlier choice.
            if(encoder && raw.size()>=16 && seq.size()>=4){
                string clues;
                for(auto& token:seq)if(!surface[token.id].empty()){
                    clues+=surface[token.id];clues+=' ';
                }
                if(!clues.empty())internal=encoder->semantic(clues);
            }
            for(size_t i=0;i<seq.size();i++){
                const auto& t=seq[i];
                auto& ids=sets[t.id];
                if(ids.empty())continue;
                // A reading/surface alias used for context alone must never
                // change the spelling of an unrelated English word.
                if(lang==2 && ((t.begin && letter(raw[t.begin-1])) ||
                   (t.end<raw.size()&&letter(raw[t.end]))))continue;
                // An unknown stretch of phonetic input can leave arbitrary
                // fragments such as a single vowel. Do not infer a reading
                // from detached fragments with no external editor context.
                if(lang!=2 && l.empty() && r.empty()){
                    auto close=[&](size_t a,size_t b){
                        return raw.substr(a,b-a).find_first_not_of(" '")==SV::npos;
                    };
                    if(!(i && close(seq[i-1].end,t.begin)) &&
                       !(i+1<seq.size() && close(t.end,seq[i+1].begin)))continue;
                }
                Context x{};
                size_t a=0,d=Side;
                for(size_t j=i;j&&a<Side;)x[a++]=seq[--j].id;
                for(size_t j=l.size();j&&a<Side;)x[a++]=l[--j].id;
                for(size_t j=i+1;j<seq.size()&&d<Time;j++)x[d++]=seq[j].id;
                for(auto& u:r)if(d<Time)x[d++]=u.id;
                // The short-window model sees the two nearest token sequences.
                // A separate topic encoder can still see evidence outside them.
                SV semanticTarget;float semanticGain=0;
                const auto* evidence=internal.used>=2?&internal:scene;
                bool whole=!t.begin && t.end==raw.size();
                if(encoder && evidence && evidence->used &&
                   (evidence->used>=2 || (whole && left.size()+right.size()>=85))){
                    float best=0,second=0;SV target;
                    for(auto j:ids){
                        float v=encoder->support(*evidence,vocab[j]);
                        if(v>best){second=best;best=v;target=vocab[j];}
                        else second=std::max(second,v);
                    }
                    if(best>1.8f && best-second>.9f){
                        if(whole){
                            result.push_back({t.begin,t.end,"ZJE"[lang],target,std::clamp(best+.55f,2.75f,4.8f)});
                            continue;
                        }
                        semanticTarget=target;semanticGain=best;
                    }
                }
                if(!a && d==Side)continue;
                // With just an external left prefix, the existing short-context
                // expert still participates, using a smaller bidirectional gain.
                auto pred=logits(t.id,x);
                // In longer English phrases a nearby verb or noun may be
                // a stronger collocation than a remote content word. Fuse
                // a second, short view with the full contextual logits.
                if(lang==2 && (a>2 || d>Side+2)){
                    auto near=x;
                    for(size_t j=2;j<Side;j++)near[j]=near[j+Side]=0;
                    auto y=logits(t.id,near);
                    for(size_t j=0;j<pred.size();j++)pred[j]=.55f*pred[j]+.45f*y[j];
                }
                collocations(t.id,x,pred);
                if(semanticGain>0)for(size_t j=0;j<ids.size();++j)
                    if(vocab[ids[j]]==semanticTarget)pred[j]+=semanticGain;
                int best=int(std::max_element(pred.begin(),pred.end())-pred.begin());
                float other=-1e20f;
                for(size_t j=0;j<pred.size();j++)if(int(j)!=best)other=std::max(other,pred[j]);
                float margin=pred[best]-other;
                if(margin<1.1f || pred[best]<.3f)continue;
                float gain=std::clamp((margin-.85f)*.65f,0.f,3.25f);
                if(seq.size()==1 && suffix.empty() && !prefix.empty())gain*=.60f;
                result.push_back({t.begin,t.end,"ZJE"[lang],vocab[ids[best]],gain});
            }
        }
        return result;
    }
};
}
