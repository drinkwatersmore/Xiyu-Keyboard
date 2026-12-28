#pragma once
#include "mitsu.hpp"
#include "core.hpp"
#include "context.hpp"
#include <deque>
#include <ostream>

namespace mitsu {
// Per-profile, bounded, most recent last. Only an app-authorized, confirmed
// utterance can enter this store. Surrounding editor context is query-only.
class Phrases {
    struct Row {
        string text,fold,key;
        unsigned count;
        // At most one derived suffix vector per confirmed sentence. The
        // editor context is never cached here or serialized into history.
        mutable size_t encodedOffset=SV::npos,encodedLength=0;
        mutable ContextModel::Vector vector{};
    };
    std::deque<Row> rows;
    static constexpr size_t Capacity=256;
    static size_t chars(SV s){
        size_t n=0;
        for(size_t i=0;i<s.size();i=next(s,i))++n;
        return n;
    }
    static bool valid(SV text,SV key){
        if(text.empty()||text.size()>256||key.size()>128||text.front()==' '||text.back()==' ')return false;
        if(chars(text)<4 || text.find_first_of("@:/\\0123456789")!=SV::npos)return false;
        for(SV s:{text,key})for(Byte b:s)if(b<32||b==127)return false;
        for(Byte b:key)if(b<128 && !letter(b) && b!=' '&&b!='-'&&b!='\'')return false;
        return text.find(' ')!=SV::npos ||
            std::any_of(text.begin(),text.end(),[](Byte b){return b>=128;});
    }
    static string label(SV s){
        bool en=false,ja=false,han=false;
        for(size_t i=0;i<s.size();i=next(s,i)){
            SV c=s.substr(i,next(s,i)-i);
            if(letter(s[i]))en=true;
            if(c>="ぁ" && c<="ヿ")ja=true;
            if(c>="一" && c<="鿿")han=true;
        }
        return en&&(ja||han)?"MIX":ja?"JA":han?"ZH":en?"EN":"USER";
    }
public:
    bool erase(SV text){
        return std::erase_if(rows,[&](const Row& x){return x.text==text;})>0;
    }
    void remember(SV text,SV keys){
        while(text.ends_with(' '))text.remove_suffix(1);
        if(!valid(text,keys))return;
        unsigned n=1;
        auto it=std::find_if(rows.begin(),rows.end(),[&](auto& r){return r.text==text;});
        string key=lower(keys);
        if(it!=rows.end()){
            n=std::min(100u,it->count+1);
            if(key.empty() || it->key.starts_with(key))key=it->key;
            rows.erase(it);
        }
        if(rows.size()>=Capacity)rows.pop_front();
        rows.push_back({string(text),lower(text),std::move(key),n});
    }
    std::vector<Candidate> predict(SV left,SV raw,SV right,unsigned limit,Mode mode,const ContextModel* encoder)const{
        if(!limit||rows.empty()||raw.size()>128)return {};
        string l=lower(tail(left,1024)),k=lower(raw),r=lower(right.substr(0,256));
        if(!k.empty() && chars(k)<3)return {};
        if(k.empty() && l.empty())return {};
        std::vector<Candidate> result;
        struct Match{size_t prefix;const Row* row;};
        std::vector<Match> matched;
        unsigned age=0;
        for(auto it=rows.rbegin();it!=rows.rend();++it,++age){
            auto& row=*it;
            if(row.count<2)continue;
            size_t n=0;
            size_t start=l.size()>row.fold.size()?l.size()-row.fold.size():0;
            for(size_t pos=l.find(row.fold[0],start);pos!=string::npos;pos=l.find(row.fold[0],pos+1)){
                if(SV(row.fold).starts_with(SV(l).substr(pos))){n=l.size()-pos;break;}
            }
            if(n==row.fold.size())continue;
            if(n && n<(Byte(row.fold[0])>=128?6u:3u))n=0;
            SV suffix=SV(row.fold).substr(n);
            if(k.empty()){if(!n)continue;}
            else if(!((!n && row.key.size()>k.size() && row.key.starts_with(k)) ||
                       (suffix.size()>k.size() && suffix.starts_with(k))))continue;
            // Do not insert a continuation that duplicates the editor suffix.
            size_t overlap=0;
            for(size_t j=std::min(suffix.size(),r.size());j;j--){
                if((Byte(suffix[suffix.size()-j])&192)==128)continue;
                if(SV(r).starts_with(suffix.substr(suffix.size()-j))){overlap=j;break;}
            }
            if(overlap==suffix.size() || (!r.empty() && suffix.starts_with(r)))continue;
            if(overlap && (!n || chars(suffix.substr(suffix.size()-overlap))<2))continue;
            auto lang=label(row.text);
            if(mode!=Mode::Auto && lang!=(mode==Mode::Chinese?"ZH":mode==Mode::Japanese?"JA":"EN"))continue;
            auto word=row.text.substr(n,suffix.size()-overlap);
            if(word.empty() || word.find_first_not_of(' ')==string::npos)continue;
            matched.push_back({n,&row});
            float score=std::log1p(float(row.count))+.045f*chars(SV(row.text).substr(0,n))+.4f/(age+1);
            result.push_back({std::move(word),std::move(lang),"prediction",score});
        }
        // Personal memory stores no context. Infer a fresh representation
        // from the words *before* the common prefix only when choices compete.
        if(encoder && result.size()>1 && !l.empty()){
            size_t last=SV::npos;
            ContextModel::Semantic query;
            for(size_t i=0;i<result.size();i++){
                auto [n,row]=matched[i];
                if(last!=n){
                    query=encoder->semantic(SV(l).substr(0,l.size()-n));last=n;
                }
                if(!query.used)continue;
                if(row->encodedOffset!=n || row->encodedLength!=result[i].text.size()){
                    row->vector=encoder->semantic(result[i].text).hidden;
                    row->encodedOffset=n;row->encodedLength=result[i].text.size();
                }
                float sim=ContextModel::similarity(query,row->vector);
                result[i].score+=std::clamp((sim-.17f)*3.4f,0.f,2.6f);
            }
        }
        std::stable_sort(result.begin(),result.end(),[](auto& a,auto& b){return a.score>b.score;});
        std::vector<Candidate> out;
        for(auto& v:result){
            if(std::none_of(out.begin(),out.end(),[&](auto& w){return w.text==v.text;}))out.push_back(std::move(v));
            if(out.size()>=std::min(limit,10u))break;
        }
        return out;
    }
    void write(std::ostream& out)const{
        for(auto& r:rows)out<<"@phrase\t"<<r.key<<'\t'<<r.text<<'\t'<<r.count<<'\n';
    }
    void load(SV key,SV text,unsigned count){
        if(!valid(text,key)||count<1||count>100||rows.size()>=Capacity)
            throw std::invalid_argument("bad phrase");
        if(std::any_of(rows.begin(),rows.end(),[&](auto& r){return r.text==text;}))
            throw std::invalid_argument("duplicate phrase");
        rows.push_back({string(text),lower(text),lower(key),count});
    }
};
}
