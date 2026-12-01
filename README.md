# Text to Calendar

Adds the long missing functionality to Android to highlight text (or share it) and then extract calendar events.
Create a calendar draft from clipboard text, a clipboard image, a shared message, or a selected photo. Compressed images go to the configured vision-capable Chat Completions model. If the model finds no usable detail and asks for a closer look, the app can send one higher-quality crop. Insert manually opens the editor, where you can attach or remove a photo. Returning from Calendar brings back the same input for editing.

To keep links from apps that share selected text as plain text, copy the selection and use **Create from clipboard**.

### Installation

Add a `secrets.properties` file to the root directory containing
the default API key to use.
```properties
DEFAULT_API_KEY="sk-..."
```

Then build the App using AndroidStudio.
