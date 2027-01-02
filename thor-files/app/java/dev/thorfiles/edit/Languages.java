package dev.thorfiles.edit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static dev.thorfiles.edit.Code.ANY_CASE;
import static dev.thorfiles.edit.Code.AT;
import static dev.thorfiles.edit.Code.AT_VARIABLE;
import static dev.thorfiles.edit.Code.BACKSLASH;
import static dev.thorfiles.edit.Code.BRACE;
import static dev.thorfiles.edit.Code.CASE;
import static dev.thorfiles.edit.Code.DALVIK;
import static dev.thorfiles.edit.Code.DOLLAR;
import static dev.thorfiles.edit.Code.DOLLAR_BRACE;
import static dev.thorfiles.edit.Code.DOLLAR_WORD;
import static dev.thorfiles.edit.Code.FIRST;
import static dev.thorfiles.edit.Code.HASH;
import static dev.thorfiles.edit.Code.HASH_BRACE;
import static dev.thorfiles.edit.Code.HERE;
import static dev.thorfiles.edit.Code.KEYS;
import static dev.thorfiles.edit.Code.KEY_WORDS;
import static dev.thorfiles.edit.Code.LABELS;
import static dev.thorfiles.edit.Code.LIFETIMES;
import static dev.thorfiles.edit.Code.LISP;
import static dev.thorfiles.edit.Code.LONG_BRACKETS;
import static dev.thorfiles.edit.Code.METHODS;
import static dev.thorfiles.edit.Code.OPTIONS;
import static dev.thorfiles.edit.Code.PERCENT;
import static dev.thorfiles.edit.Code.RAW;
import static dev.thorfiles.edit.Code.REGEX;
import static dev.thorfiles.edit.Code.SCRIPT;
import static dev.thorfiles.edit.Code.SPACED;
import static dev.thorfiles.edit.Code.SYMBOLS;

/** The languages that the editor knows, and which one a file is in. */
public final class Languages {
    private static final class Entry {
        final String name, files;
        final Supplier<Syntax> make;
        Syntax made;

        Entry(String name, String files, Supplier<Syntax> make) {
            this.name = name;
            this.files = files;
            this.make = make;
        }
    }

    private static final Map<String, Entry> BY_NAME = new HashMap<>(), BY_FILE = new HashMap<>();
    private static final List<String> NAMES = new ArrayList<>();

    private static final String C_WORDS = "auto break case const continue default do else enum extern for goto if inline register restrict return sizeof static struct switch "
            + "typedef union volatile while _Alignas _Alignof _Atomic _Generic _Noreturn _Static_assert _Thread_local alignas alignof static_assert thread_local typeof constexpr asm";
    private static final String C_TYPES = "void char short int long float double signed unsigned bool _Bool size_t ssize_t ptrdiff_t intptr_t uintptr_t int8_t int16_t int32_t int64_t "
            + "uint8_t uint16_t uint32_t uint64_t wchar_t char8_t char16_t char32_t FILE va_list off_t time_t u8 u16 u32 u64 s8 s16 s32 s64";
    private static final String C_CONSTANTS = "true false NULL nullptr stdin stdout stderr EOF";
    private static final String SCRIPT_WORDS = "as async await break case catch class const continue debugger default delete do else export extends finally for from function get if import in "
            + "instanceof let new of return set static super switch this throw try typeof var void while with yield";

    /** PHP without the HTML around it. */
    static final Code PHP = new Code("PHP").with(DOLLAR | CASE | HERE | AT)
            .words("abstract and array as break callable case catch class clone const continue declare default do echo else elseif empty enddeclare endfor endforeach endif endswitch "
                    + "endwhile enum extends final finally fn for foreach function global goto if implements include include_once instanceof insteadof interface isset list match namespace "
                    + "new or print private protected public readonly require require_once return static switch throw trait try unset use var while xor yield")
            .types("bool int float string object mixed void iterable never self parent").constants("true false null TRUE FALSE NULL __DIR__ __FILE__ __LINE__ __CLASS__ __FUNCTION__ __METHOD__ PHP_EOL")
            .line("//", "#").block("/*", "*/").lines("\"", DOLLAR_WORD).lines("'", 0).lines("`", DOLLAR_WORD);

    private static Code c(String name) {
        return new Code(name).with(HASH | METHODS | CASE | RAW).words(C_WORDS).types(C_TYPES).constants(C_CONSTANTS)
                .line("//").block("/*", "*/").quote("\"", 0).quote("'", 0).prefixes("LuU8");
    }

    private static Code script(String name) {
        return new Code(name).with(CASE | AT | REGEX | SCRIPT).words(SCRIPT_WORDS).constants("true false null undefined NaN Infinity").variables("arguments globalThis window document console module exports require process")
                .line("//").block("/*", "*/").quote("\"", 0).quote("'", 0).lines("`", DOLLAR_BRACE);
    }

    private static Code values(String comment) {
        return new Code("").with(SPACED | DOLLAR | PERCENT).constants("true false yes no on off null none enabled disabled True False Yes No On Off TRUE FALSE YES NO ON OFF")
                .line(comment).quote("\"", 0).plain("'", "'", false, false);
    }

    private static void add(String name, String files, Supplier<Syntax> make) {
        Entry e = new Entry(name, files, make);
        NAMES.add(name);
        BY_NAME.put(name.toLowerCase(Locale.ROOT), e);
        for (String f : files.split(" ")) BY_FILE.putIfAbsent(f, e);
    }

    static {
        add("Plain text", ".txt .text .nfo .me", () -> Syntax.NONE);
        add("Assembly", ".asm .s .nasm .inc", () -> new Code("Assembly").with(FIRST | LABELS | ANY_CASE | HASH).more(".").line(";", "//", "@").block("/*", "*/").quote("\"", 0).quote("'", 0)
                .types("byte word dword qword ptr db dw dd dq resb resw resd resq")
                .variables("eax ebx ecx edx esi edi ebp esp rax rbx rcx rdx rsi rdi rbp rsp al ah bl bh cl ch dl dh ax bx cx dx sp lr pc fp ip xzr wzr r0 r1 r2 r3 r4 r5 r6 r7 r8 r9 r10 r11 r12 r13 r14 r15 "
                        + "x0 x1 x2 x3 x4 x5 x6 x7 x8 x9 x10 x11 x12 x13 x14 x15 x16 x17 x18 x19 x20 x21 x22 x23 x24 x25 x26 x27 x28 x29 x30 w0 w1 w2 w3 w4 w5 w6 w7 w8 w9 w10 w11 w12"));
        add("Batch", ".bat .cmd", () -> new Code("Batch").with(ANY_CASE | PERCENT | SPACED | SYMBOLS).line("rem", "::").quote("\"", 0)
                .words("assoc break call cd chdir cls color copy date del dir do echo else endlocal erase exist exit for ftype goto if in md mkdir mklink move not path pause popd prompt pushd rd ren rename "
                        + "rmdir set setlocal shift start time title type ver verify vol defined errorlevel equ neq lss leq gtr geq").constants("on off nul con"));
        add("C", ".c .h", () -> c("C"));
        add("C++", ".cpp .cc .cxx .hpp .hh .hxx .ino .pde .tpp .ipp", () -> c("C++").words("and and_eq bitand bitor catch class co_await co_return co_yield compl concept const_cast consteval constinit decltype delete "
                + "dynamic_cast explicit export final friend mutable namespace new noexcept not operator or override private protected public reinterpret_cast requires static_cast template this throw try typeid "
                + "typename using virtual xor").types("string vector map set unordered_map unique_ptr shared_ptr optional pair tuple array"));
        add("C#", ".cs .csx", () -> new Code("C#").with(CASE | METHODS | HASH).line("//").block("/*", "*/")
                .words("abstract as async await base break case catch checked class const continue default delegate do else enum event explicit extern finally fixed for foreach get goto if implicit in init interface "
                        + "internal is lock namespace new operator out override params partial private protected public readonly record ref required return sealed set sizeof stackalloc static struct switch this throw "
                        + "try typeof unchecked unsafe using value virtual volatile when where while with yield")
                .types("bool byte char decimal double dynamic float int long nint nuint object sbyte short string uint ulong ushort var void").constants("true false null")
                .add(new Code.Quote("$\"", "\"", '\\', false, BRACE, false)).plain("@\"", "\"", true, true).plain("\"\"\"", "\"\"\"", true, false).quote("\"", 0).quote("'", 0));
        add("Clojure", ".clj .cljs .cljc .edn", () -> lisp("Clojure").constants("true false nil").words("fn let loop recur if when cond do ns require use import case try catch throw for doseq"));
        add("CMake", ".cmake cmakelists.txt", () -> new Code("CMake").with(DOLLAR | ANY_CASE | CASE).line("#").lines("\"", DOLLAR_BRACE)
                .words("if elseif else endif foreach endforeach while endwhile function endfunction macro endmacro return break continue include set unset option project cmake_minimum_required add_executable "
                        + "add_library target_link_libraries target_include_directories find_package message install").constants("on off true false"));
        add("CSS", ".css", () -> new Css("CSS", false));
        add("CoffeeScript", ".coffee", () -> script("CoffeeScript").words("unless until then and or not is isnt when by loop own yes no on off").line("#").lines("\"\"\"", HASH_BRACE));
        add("D", ".d", () -> c("D").words("alias abstract assert body class debug delegate deprecated export final finally foreach function immutable import in interface invariant is lazy mixin module new out override "
                + "package private protected public pure ref scope shared super synchronized template this throw try unittest version with").types("byte ubyte uint ulong ushort string real cent"));
        add("Dart", ".dart", () -> new Code("Dart").with(CASE | AT | METHODS).line("//").block("/*", "*/").nested().lines("\"\"\"", DOLLAR_WORD).lines("'''", DOLLAR_WORD).quote("\"", DOLLAR_WORD).quote("'", DOLLAR_WORD)
                .words("abstract as assert async await base break case catch class const continue covariant default deferred do dynamic else enum export extends extension external factory final finally for get hide if "
                        + "implements import in interface is late library mixin new of on operator part required rethrow return sealed set show static super switch sync this throw try typedef var when while with yield")
                .types("int double num bool void Never").constants("true false null"));
        add("Diff", ".diff .patch .rej", () -> Marks.DIFF);
        add("Dockerfile", ".dockerfile dockerfile containerfile", () -> new Code("Dockerfile").with(FIRST | DOLLAR | SPACED | OPTIONS).line("#").quote("\"", DOLLAR_WORD).quote("'", 0));
        add("Elixir", ".ex .exs", () -> new Code("Elixir").with(CASE | SYMBOLS | AT_VARIABLE).more("?!").line("#").lines("\"\"\"", HASH_BRACE).lines("\"", HASH_BRACE).lines("'", HASH_BRACE).deeper("do -> { ( [ else")
                .words("after alias and case catch cond def defdelegate defexception defguard defimpl defmacro defmodule defp defprotocol defstruct do else end fn for if import in not or quote raise receive require rescue "
                        + "super throw try unless unquote use when with").constants("true false nil"));
        add("Erlang", ".erl .hrl", () -> new Code("Erlang").with(CASE).line("%").lines("\"", 0).quote("'", 0).words("after and andalso begin bnot bor case catch cond div end fun if let not of or orelse receive rem try when xor"));
        add("F#", ".fs .fsx .fsi", () -> ml("F#"));
        add("Fortran", ".f .f90 .f95 .for", () -> new Code("Fortran").with(ANY_CASE).line("!").plain("\"", "\"", false, true).plain("'", "'", false, true)
                .words("allocatable allocate call case close contains continue cycle deallocate dimension do else elseif end enddo endif exit format function goto if implicit in inout intent interface module none only open out "
                        + "parameter pointer print program public private read recursive result return select stop subroutine then type use where while write").types("integer real double precision complex logical character"));
        add("GDScript", ".gd", () -> new Code("GDScript").with(CASE | AT | DOLLAR).line("#").lines("\"\"\"", 0).quote("\"", 0).quote("'", 0).deeper(": { ( [")
                .words("and as assert await break breakpoint class class_name const continue elif else enum export extends for func if in is match not onready or pass preload return self setget signal static super tool var while yield")
                .types("int float bool void").constants("true false null PI TAU INF NAN"));
        add("Go", ".go", () -> new Code("Go").with(CASE).line("//").block("/*", "*/").quote("\"", 0).quote("'", 0).plain("`", "`", true, false)
                .words("break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var")
                .types("any bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr").constants("true false nil iota")
                .functions("append cap clear close copy delete len make max min new panic print println recover"));
        add("GraphQL", ".graphql .gql", () -> new Code("GraphQL").with(CASE | AT | DOLLAR).line("#").lines("\"\"\"", 0).quote("\"", 0)
                .words("directive enum extend fragment implements input interface mutation on query scalar schema subscription type union").constants("true false null"));
        add("Groovy", ".groovy .gradle .gvy jenkinsfile", () -> java("Groovy").with(REGEX).words("as def in trait it").lines("\"\"\"", DOLLAR_BRACE).lines("'''", 0).quote("\"", DOLLAR_BRACE));
        add("Haskell", ".hs .lhs", () -> new Code("Haskell").with(CASE).more("'").line("--").block("{-", "-}").nested().quote("\"", 0).deeper("where = do of -> then else {")
                .words("case class data default deriving do else forall foreign if import in infix infixl infixr instance let module newtype of qualified then type where"));
        add("HTML", ".html .htm .xhtml .shtml .vue .svelte .jsp .asp .aspx .hbs .ejs", () -> new Markup("HTML", true));
        add("INI", ".ini .cfg .conf .config .inf .reg .editorconfig .gitconfig .gitmodules .desktop .service .socket .timer .cht .opt .slangp .glslp .cgp .theme .npmrc", () -> new Marks.Ini("INI", values(";").line("#")));
        add("Java", ".java .aidl", () -> java("Java").lines("\"\"\"", 0).quote("\"", 0));
        add("JavaScript", ".js .mjs .cjs .jsx", () -> script("JavaScript"));
        add("JSON", ".json .jsonc .json5 .geojson .webmanifest .lpl .ipynb .har .topojson .map .gltf .lock", () -> new Code("JSON").with(KEYS | KEY_WORDS).line("//").block("/*", "*/").quote("\"", 0).quote("'", 0)
                .constants("true false null NaN Infinity"));
        add("Julia", ".jl", () -> new Code("Julia").with(CASE | AT).starters("function if elseif else for while begin let try catch finally struct mutable module macro quote").more("!").line("#").block("#=", "=#").nested().lines("\"\"\"", DOLLAR_WORD).quote("\"", DOLLAR_WORD).quote("'", 0)
                .words("abstract baremodule begin break catch const continue do else elseif end export finally for function global if import in isa let local macro module mutable primitive quote return struct try type using where while")
                .constants("true false nothing missing Inf NaN pi"));
        add("Kotlin", ".kt .kts", () -> new Code("Kotlin").with(CASE | AT).line("//").block("/*", "*/").nested().lines("\"\"\"", DOLLAR_WORD).quote("\"", DOLLAR_WORD).quote("'", 0)
                .words("abstract actual annotation as break by catch class companion const constructor continue crossinline data do else enum expect external final finally for fun get if import in infix init inline inner "
                        + "interface internal is it lateinit noinline object open operator out override package private protected public reified return sealed set super suspend tailrec this throw try typealias typeof val value var "
                        + "vararg when where while").constants("true false null"));
        add("LaTeX", ".tex .sty .cls .bib .ltx", () -> Marks.TEX);
        add("Less", ".less", () -> new Css("Less", true));
        add("Lisp", ".lisp .lsp .cl .el .scm .ss .rkt", () -> lisp("Lisp").constants("t nil #t #f").words("lambda let let* letrec if cond case when unless progn begin setq setf quote loop do and or not"));
        add("Log", ".log .logcat", () -> Marks.LOG);
        add("Lua", ".lua .luau .wlua .rockspec", () -> new Code("Lua").with(LONG_BRACKETS).line("--").quote("\"", 0).quote("'", 0).deeper("{ ( then do else repeat").starters("function local")
                .words("and break do else elseif end for function goto if in local not or repeat return then until while").constants("true false nil _G _VERSION").variables("self")
                .functions("assert collectgarbage dofile error getmetatable ipairs load next pairs pcall print rawget rawset require select setmetatable tonumber tostring type unpack xpcall"));
        add("Makefile", ".mk .mak makefile gnumakefile", () -> new Code("Makefile").with(DOLLAR | LABELS | SPACED | KEY_WORDS).more(".-/%").line("#").quote("\"", DOLLAR_WORD).quote("'", 0)
                .words("ifeq ifneq ifdef ifndef else endif include -include sinclude define endef export unexport override vpath .PHONY .SUFFIXES .DEFAULT .SECONDARY"));
        add("Markdown", ".md .markdown .mdown .mkd .mdx .rmd readme", Markdown::new);
        add("MATLAB", ".m .mat", () -> new Code("MATLAB").starters("function if elseif else for while switch case otherwise try catch classdef methods properties parfor").line("%", "...").block("%{", "%}").plain("\"", "\"", false, true).plain("'", "'", false, true)
                .words("break case catch classdef continue else elseif end for function global if methods otherwise parfor persistent properties return switch try while").constants("true false pi inf nan eps"));
        add("Nix", ".nix", () -> new Code("Nix").line("#").block("/*", "*/").lines("''", DOLLAR_BRACE).lines("\"", DOLLAR_BRACE).more("-'").words("assert else if in inherit let or rec then with import").constants("true false null"));
        add("Objective-C", ".mm", () -> c("Objective-C").with(AT).words("@interface @implementation @end @protocol @property @synthesize @dynamic @class @public @private @protected @try @catch @finally @throw @selector @import "
                + "@autoreleasepool @synchronized @optional @required self super in").types("id instancetype BOOL SEL IMP Class").constants("YES NO nil Nil"));
        add("OCaml", ".ml .mli", () -> ml("OCaml"));
        add("Pascal", ".pas .pp .dpr .lpr .dfm", () -> new Code("Pascal").with(ANY_CASE).line("//").block("{", "}").block("(*", "*)").plain("'", "'", false, true).deeper("begin then do else of var try repeat")
                .words("and array as begin case class const constructor destructor div do downto else end except exports file finalization finally for function goto if implementation in inherited initialization inline interface "
                        + "is label library mod not object of on operator or out override packed private procedure program property protected public published raise record repeat set shl shr then to try type unit until uses var "
                        + "virtual while with xor").types("boolean byte cardinal char double extended int64 integer longint longword pointer real shortint single smallint string word").constants("true false nil"));
        add("Perl", ".pl .pm .pod .t", () -> new Code("Perl").with(DOLLAR | AT_VARIABLE | HERE | REGEX).line("#").lines("\"", DOLLAR_WORD).lines("'", 0).lines("`", DOLLAR_WORD)
                .words("and cmp continue do else elsif eq eval for foreach ge goto gt if last le local lt my ne next no not or our package redo require return sub unless until use wantarray while xor x")
                .functions("bless chomp chop chr close defined delete die each exists grep index join keys lc length map open ord pop print printf push ref reverse say scalar shift sort splice split sprintf substr uc undef unlink "
                        + "unshift values warn"));
        add("PHP", ".php .phtml .php5 .php7 .phps", () -> new Markup("PHP", true));
        add("PowerShell", ".ps1 .psm1 .psd1", () -> new Code("PowerShell").with(DOLLAR | ANY_CASE | OPTIONS).more("-").line("#").block("<#", "#>").plain("@\"", "\"@", true, false).plain("@'", "'@", true, false)
                .add(new Code.Quote("\"", "\"", '`', true, DOLLAR_WORD, true)).plain("'", "'", true, true)
                .words("begin break catch class continue data do dynamicparam else elseif end enum exit filter finally for foreach from function hidden if in param process return static switch throw trap try until using while"));
        add("Properties", ".properties .prop .env .envrc", () -> new Marks.Ini("Properties", values("#").line(";")));
        add("Protocol Buffers", ".proto", () -> new Code("Protocol Buffers").with(CASE).line("//").block("/*", "*/").quote("\"", 0).quote("'", 0)
                .words("enum extend extensions import map message oneof option optional package public repeated required reserved returns rpc service stream syntax to")
                .types("bool bytes double fixed32 fixed64 float int32 int64 sfixed32 sfixed64 sint32 sint64 string uint32 uint64").constants("true false"));
        add("Python", ".py .pyw .pyi .pyx .rpy sconstruct sconscript", () -> new Code("Python").with(CASE | AT).line("#").deeper(": { ( [")
                .add(new Code.Quote("f\"\"\"", "\"\"\"", '\\', true, BRACE, false)).add(new Code.Quote("f'''", "'''", '\\', true, BRACE, false)).add(new Code.Quote("f\"", "\"", '\\', false, BRACE, false)).add(new Code.Quote("f'", "'", '\\', false, BRACE, false))
                .lines("\"\"\"", 0).lines("'''", 0).quote("\"", 0).quote("'", 0).prefixes("rRbBuUfF")
                .words("and as assert async await break case class continue def del elif else except finally for from global if import in is lambda match nonlocal not or pass raise return try while with yield")
                .constants("True False None NotImplemented __name__ __file__").variables("self cls")
                .types("int float str bool bytes list dict set tuple object complex frozenset bytearray")
                .functions("print len range open enumerate zip map filter sorted reversed isinstance issubclass super type input abs min max sum any all iter next repr round getattr setattr hasattr"));
        add("R", ".r .rprofile", () -> new Code("R").more(".").line("#").quote("\"", 0).quote("'", 0).words("break else for function if in next repeat return while library require").constants("TRUE FALSE NULL NA Inf NaN T F"));
        add("Ruby", ".rb .rake .gemspec .ru gemfile rakefile vagrantfile podfile fastfile", () -> new Code("Ruby").with(CASE | SYMBOLS | AT_VARIABLE | DOLLAR | HERE | REGEX).more("?!").line("#").block("=begin", "=end")
                .lines("\"", HASH_BRACE).lines("'", 0).lines("`", HASH_BRACE).deeper("do { ( [ | else ensure rescue").starters("def class module if unless while until case begin for elsif when")
                .words("alias and begin BEGIN break case class def defined? do else elsif end END ensure extend for if in include loop module next not or private protected public raise redo require require_relative rescue retry return "
                        + "super then undef unless until when while yield attr_accessor attr_reader attr_writer puts lambda proc").constants("true false nil __FILE__ __LINE__").variables("self"));
        add("Rust", ".rs", () -> new Code("Rust").with(CASE | LIFETIMES | RAW).line("//").block("/*", "*/").nested().lines("\"", 0).prefixes("bc")
                .words("as async await break const continue crate dyn else enum extern fn for if impl in let loop macro_rules match mod move mut pub ref return static struct super trait type union unsafe use where while yield")
                .types("bool char f32 f64 i8 i16 i32 i64 i128 isize str u8 u16 u32 u64 u128 usize").constants("true false").variables("self Self"));
        add("Scala", ".scala .sc .sbt", () -> new Code("Scala").with(CASE | AT).line("//").block("/*", "*/").nested().lines("\"\"\"", DOLLAR_WORD).quote("\"", DOLLAR_WORD).quote("'", 0).deeper("{ ( [ = =>")
                .words("abstract case catch class def do else enum export extends extension final finally for forSome given if implicit import inline lazy match new object opaque open override package private protected return "
                        + "sealed super then this throw trait transparent try type using val var while with yield").constants("true false null"));
        add("SCSS", ".scss .sass", () -> new Css("SCSS", true));
        add("Shader", ".glsl .vert .frag .geom .comp .tesc .tese .hlsl .fx .fxh .cg .slang .metal .wgsl .shader .usf", () -> c("Shader").with(AT)
                .words("attribute buffer centroid coherent discard flat highp in inout invariant layout lowp mediump noperspective out patch precise precision readonly sample shared smooth subroutine uniform varying writeonly "
                        + "cbuffer technique pass fn let var fragment vertex kernel")
                .types("vec2 vec3 vec4 ivec2 ivec3 ivec4 uvec2 uvec3 uvec4 bvec2 bvec3 bvec4 mat2 mat3 mat4 sampler sampler1D sampler2D sampler3D samplerCube texture2D float2 float3 float4 float2x2 float3x3 float4x4 half half2 half3 "
                        + "half4 int2 int3 int4 uint uint2 uint3 uint4 Texture2D SamplerState matrix vector f32 i32 u32")
                .variables("gl_Position gl_FragColor gl_FragCoord gl_VertexID gl_InstanceID"));
        add("Shell", ".sh .bash .zsh .ksh .fish .command .ebuild .bashrc .zshrc .profile .bash_profile .bash_aliases .zprofile .zshenv pkgbuild apkbuild", () -> new Code("Shell").with(DOLLAR | HERE | SPACED | OPTIONS | SCRIPT).line("#")
                .lines("\"", DOLLAR_WORD).plain("'", "'", true, false).lines("`", DOLLAR_WORD).more("-").deeper("{ ( then do else in")
                .words("if then else elif fi for while until do done case esac in function select time return exit break continue local export readonly declare typeset unset shift source alias trap set eval exec")
                .functions("echo printf read cd pwd test ls cp mv rm mkdir rmdir ln cat grep sed awk find sort uniq head tail cut tr wc xargs chmod chown tar zip unzip gzip curl wget ssh scp git sudo su adb am pm getprop setprop kill ps mount umount")
                .constants("true false"));
        add("Smali", ".smali", () -> new Code("Smali").with(FIRST | SYMBOLS | DALVIK).more("-/.").line("#").quote("\"", 0)
                .words(".class .super .source .implements .field .method .registers .locals .param .prologue .line .annotation .subannotation .enum .catch .catchall .array-data .packed-switch .sparse-switch .local .restart "
                        + "public private protected static final synthetic bridge constructor abstract native synchronized volatile transient varargs declared-synchronized interface annotation system runtime build")
                .variables("v0 v1 v2 v3 v4 v5 v6 v7 v8 v9 v10 v11 v12 v13 v14 v15 v16 p0 p1 p2 p3 p4 p5 p6 p7 p8").constants("true false null"));
        add("SQL", ".sql .ddl .dml .pgsql .mysql .psql", () -> new Code("SQL").with(ANY_CASE).line("--", "#").block("/*", "*/").plain("'", "'", true, true).plain("\"", "\"", false, true).plain("`", "`", false, false)
                .words("add all alter analyze and any as asc attach autoincrement before begin between by cascade case cast check collate column commit conflict constraint create cross cursor database declare default deferrable "
                        + "delete desc detach distinct do drop each else end escape except exists explain fetch for foreign from full function grant group having if ignore immediate in index inner insert instead intersect into is "
                        + "join key left like limit materialized merge natural no not of offset on only or order outer over partition plan pragma primary procedure raise recursive references reindex release rename replace returning "
                        + "revoke right rollback row rows savepoint schema select sequence set table temp temporary then to transaction trigger truncate union unique update using vacuum values view virtual when where window with")
                .types("bigint binary bit blob bool boolean byte char date datetime decimal double enum float int integer interval json jsonb mediumint mediumtext money nchar numeric nvarchar precision real serial smallint text time "
                        + "timestamp tinyint uuid varbinary varchar xml year").constants("null true false current_date current_time current_timestamp")
                .functions("abs avg coalesce concat count date_format ifnull instr length lower max min nullif now printf random round row_number strftime substr sum trim upper"));
        add("Swift", ".swift", () -> new Code("Swift").with(CASE | AT | HASH).line("//").block("/*", "*/").nested().lines("\"\"\"", BACKSLASH).quote("\"", BACKSLASH)
                .words("actor any as associatedtype async await break case catch class continue convenience default defer deinit didSet do dynamic else enum extension fallthrough fileprivate final for func get guard if import in "
                        + "indirect infix init inout internal is isolated lazy let mutating nonisolated nonmutating open operator optional override postfix prefix private protocol public repeat required rethrows return set some static "
                        + "struct subscript super switch throw throws try typealias unowned var weak where while willSet").constants("true false nil").variables("self Self"));
        add("Terraform", ".tf .tfvars .hcl", () -> new Code("Terraform").with(KEY_WORDS).more("-").line("#", "//").block("/*", "*/").quote("\"", DOLLAR_BRACE)
                .words("data dynamic for for_each if in locals module output provider provisioner resource terraform variable").constants("true false null"));
        add("TOML", ".toml .flake8 cargo.lock poetry.lock pipfile", () -> new Marks.Ini("TOML", new Code("").line("#").lines("\"\"\"", 0).plain("'''", "'''", true, false).quote("\"", 0).plain("'", "'", false, false).constants("true false inf nan")));
        add("TypeScript", ".ts .tsx .mts .cts", () -> script("TypeScript").words("abstract declare enum implements infer interface is keyof module namespace override private protected public readonly satisfies type unique")
                .types("any bigint boolean never number object string symbol unknown"));
        add("Verilog", ".v .sv .svh .vh", () -> new Code("Verilog").line("//").block("/*", "*/").quote("\"", 0).more("$")
                .words("always always_comb always_ff always_latch assign begin case casex casez class default disable else end endcase endclass endfunction endgenerate endinterface endmodule endpackage endtask for forever function "
                        + "generate if import initial inout input interface localparam module negedge output package parameter posedge repeat return task typedef while").types("bit byte integer int logic real reg signed tri unsigned wire"));
        add("Vim script", ".vim .vimrc", () -> new Code("Vim script").with(SPACED).line("\"").quote("'", 0)
                .words("augroup autocmd call catch echo else elseif endfor endfunction endif endtry endwhile execute finally for function if let map nmap nnoremap noremap return set syntax throw try unlet vmap while"));
        add("Visual Basic", ".vb .vbs .bas .frm", () -> new Code("Visual Basic").with(ANY_CASE).line("'", "rem").plain("\"", "\"", false, true)
                .words("and as byref byval call case catch class const declare dim do each else elseif end enum exit finally for friend function get goto handles if implements imports in inherits interface is let lib loop me mod "
                        + "module mybase namespace new next not of on option optional or overrides private property protected public redim resume return select set shared static step structure sub then throw to try until using wend "
                        + "when while with withevents").types("boolean byte char date decimal double integer long object short single string variant").constants("true false nothing null empty"));
        add("XML", ".xml .svg .xsl .xslt .xsd .plist .rss .atom .kml .gpx .iml .csproj .vcxproj .props .targets .resx .xaml .storyboard .fxml .opf .ncx .wsdl .config .dae .glade .ui .manifest", () -> new Markup("XML", false));
        add("YAML", ".yaml .yml .clang-format .clang-tidy", Yaml::new);
        add("Zig", ".zig .zon", () -> new Code("Zig").with(CASE).line("//").quote("\"", 0).quote("'", 0)
                .words("align allowzero and anyframe anytype asm async await break catch comptime const continue defer else enum errdefer error export extern fn for if inline noalias opaque or orelse packed pub resume return "
                        + "struct suspend switch test threadlocal try union unreachable usingnamespace var volatile while").types("bool f16 f32 f64 i8 i16 i32 i64 isize type u8 u16 u32 u64 usize void noreturn").constants("true false null undefined"));
    }

    private Languages() {
    }

    private static Code java(String name) {
        return new Code(name).with(CASE | AT | METHODS).line("//").block("/*", "*/").quote("'", 0)
                .words("abstract assert break case catch class const continue default do else enum exports extends final finally for goto if implements import instanceof interface module native new non-sealed open opens package "
                        + "permits private protected public record requires return sealed static strictfp super switch synchronized this throw throws transient try uses var volatile while with yield")
                .types("boolean byte char double float int long short void").constants("true false null");
    }

    private static Code lisp(String name) {
        return new Code(name).with(LISP).more("-+*/<>=!?.:&%#").line(";").block("#|", "|#").nested().lines("\"", 0).deeper("(");
    }

    private static Code ml(String name) {
        return new Code(name).with(CASE).more("'").line(name.equals("F#") ? "//" : "(*)").block("(*", "*)").nested().lines("\"\"\"", 0).lines("\"", 0).deeper("= -> { ( [ begin struct then else with")
                .words("abstract and as assert begin class constraint default delegate do done downto elif else end exception extern finally for fun function functor global if in include inherit inline interface internal lazy let "
                        + "match member method module mutable namespace new nonrec object of open or override private public rec return sig static struct then to try type upcast use val virtual void when while with yield")
                .types("int float bool string char unit list array option").constants("true false null None");
    }

    /** All names in order of the alphabet, plain text first. */
    public static List<String> names() {
        return Collections.unmodifiableList(NAMES);
    }

    private static Syntax get(Entry e) {
        synchronized (e) {
            if (e.made == null) e.made = e.make.get();
            return e.made;
        }
    }

    public static Syntax named(String name) {
        Entry e = BY_NAME.get(name.toLowerCase(Locale.ROOT));
        return e == null ? Syntax.NONE : get(e);
    }

    /** The language that a code block in Markdown names; null if it isn't known. */
    public static Syntax byWord(String word) {
        if (word.isEmpty()) return null;
        String w = word.toLowerCase(Locale.ROOT);
        Entry e = BY_NAME.get(w);
        if (e == null) e = BY_FILE.get("." + w);
        if (e == null && (w.equals("console") || w.equals("shell-session") || w.equals("terminal"))) e = BY_NAME.get("shell");
        if (e == null && w.equals("golang")) e = BY_NAME.get("go");
        if (e == null && w.equals("csharp")) e = BY_NAME.get("c#");
        return e == null || e.name.equals("Markdown") ? null : get(e);
    }

    /** Whether a file's name says that it is text in one of these languages. */
    public static boolean knows(String file) {
        return entry(file) != null;
    }

    private static Entry entry(String file) {
        String n = file.toLowerCase(Locale.ROOT);
        Entry e = BY_FILE.get(n);
        // Names such as Makefile.am or build.gradle.kts: the last ending counts.
        int dot = n.lastIndexOf('.');
        if (e == null && dot >= 0) e = BY_FILE.get(n.substring(dot));
        if (e == null && dot > 0 && (n.endsWith(".bak") || n.endsWith(".orig") || n.endsWith(".old") || n.endsWith(".in") || n.endsWith(".sample") || n.endsWith(".template"))) return entry(n.substring(0, dot));
        if (e == null && (n.startsWith("dockerfile") || n.startsWith("makefile"))) e = BY_FILE.get(n.startsWith("d") ? "dockerfile" : "makefile");
        return e;
    }

    /** The language of a file, by its name or else by how it starts. */
    public static Syntax of(String file, CharSequence start) {
        Entry e = entry(file);
        String s = start.subSequence(0, Math.min(start.length(), 1000)).toString();
        if (e != null && !e.name.equals("Plain text")) {
            // The same ending stands for two languages.
            if (e.name.equals("MATLAB") && (s.contains("#import") || s.contains("@interface") || s.contains("@implementation") || s.contains("#include"))) return named("Objective-C");
            if (e.name.equals("C") && (s.contains("@interface") || s.contains("#import <"))) return named("Objective-C");
            return get(e);
        }
        String t = s.trim();
        if (t.startsWith("#!")) {
            String line = t.substring(0, t.indexOf('\n') < 0 ? t.length() : t.indexOf('\n'));
            for (String[] k : new String[][]{{"python", "Python"}, {"node", "JavaScript"}, {"perl", "Perl"}, {"ruby", "Ruby"}, {"lua", "Lua"}, {"php", "PHP"}, {"pwsh", "PowerShell"}, {"sh", "Shell"}}) {
                if (line.contains(k[0])) return named(k[1]);
            }
        }
        if (e != null) return get(e);
        if (t.startsWith("<?php")) return named("PHP");
        if (t.startsWith("<?xml")) return named("XML");
        if (t.regionMatches(true, 0, "<!doctype html", 0, 14) || t.regionMatches(true, 0, "<html", 0, 5)) return named("HTML");
        if (t.startsWith("diff --git") || t.startsWith("--- a/")) return named("Diff");
        if (t.startsWith("{\"") || t.startsWith("{\n") && t.contains("\":") || t.startsWith("[{")) return named("JSON");
        if (t.startsWith("--------- beginning of")) return named("Log");
        return Syntax.NONE;
    }
}
