
               ┌────────┐               ┌────────────┐
Client  ──────▶│  POST  │──────────────▶│ save USER  │
               │ /msg   │               └────────────┘
               └────────┘                       │
                   │ enqueue job                ▼
                   │                     ┌─────────────┐
                   │                     │  LLM worker │
                   │◀──── websockets ◀───│  (stream)   │
                   │                     └─────────────┘
                   ▼
           update DOM incrementally
