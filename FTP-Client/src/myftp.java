import java.net.*;
import java.util.HashMap;
import java.io.*;

public class myftp {

	private Socket socket = null;
	private Socket threadSocket = null;
	private BufferedReader input = null;
	private DataOutputStream out = null;
	private DataInputStream in = null;
	private DataOutputStream out1 = null;
	private DataInputStream in1 = null;
	private boolean newThread = false;
	private String path;
	private static HashMap<Integer, ClientThread> threadList = new HashMap<>();

	public myftp(String name, int nport, int tport) {
		try {
			socket = new Socket(name, nport);
			System.out.println("Connected");
			input = new BufferedReader(new InputStreamReader(System.in));
			out = new DataOutputStream(socket.getOutputStream());
			in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
		} catch (UnknownHostException uhe) {
			System.out.println(uhe);
		} catch (IOException ioe) {
			System.out.println(ioe);
		}

		String line = "";
		String msg = "";
		String[] msg1 = null;

		// Only the main thread ever touches out/in, so no synchronization is needed
		// on stream access. ClientThread exclusively uses out1/in1.
		while (!line.equals("quit")) {
			try {
				System.out.print("myftp> ");
				line = input.readLine();

				if (line.endsWith("&")) {
					newThread = true;
					msg1 = line.split(" ");
					if (msg1[0].equals("get") || msg1[0].equals("put")) {
						if (msg1[1].endsWith("&"))
							msg1[1] = msg1[1].substring(0, msg1[1].length() - 1);
					}
				}

				out.writeUTF(line);

				if (newThread) {
					path = in.readUTF();
					threadSocket = new Socket(name, nport);
					out1 = new DataOutputStream(threadSocket.getOutputStream());
					in1 = new DataInputStream(new BufferedInputStream(threadSocket.getInputStream()));
				}

				msg = newThread ? in1.readUTF() : in.readUTF();

				if (!msg.equals("quit")) {
					if (msg.equals("terminate")) {
						int cmdID = in.readInt();
						if (threadList.get(cmdID) == null) {
							System.out.println("Command " + cmdID + " is not in operation.\n");
						} else {
							threadList.get(cmdID).setTerm(true);
							System.out.println("Command " + cmdID + " is terminating.\n");
						}
					} else if (!newThread && msg.equals("get")) {
						int cmdID = in.readInt();
						System.out.println("Command ID: " + cmdID);
						String fileName1 = in.readUTF();
						boolean fileExists = in.readBoolean();

						if (fileExists) {
							int size = in.readInt();
							byte[] bytes = new byte[size];
							FileOutputStream fos = new FileOutputStream(fileName1);
							BufferedOutputStream bos = new BufferedOutputStream(fos);
							int offset = 0;
							int end = 0;

							while (offset < size) {
								end = ((offset + 1000) < size) ? 1000 : size - offset;
								in.readFully(bytes, offset, end);
								bos.write(bytes, offset, end);
								offset += end;
							}
							bos.close();
							System.out.println("File " + fileName1 + " has been downloaded.\n");
						} else {
							System.out.println("Error: File does not exist.\n");
						}
					} else if (!newThread && msg.equals("put")) {
						int cmdID = in.readInt();
						System.out.println("Command ID: " + cmdID);
						String fileName = in.readUTF();
						File file = new File(fileName);

						if (file.exists()) {
							out.writeBoolean(true);
							byte[] bytes = new byte[(int) file.length()];
							int size = bytes.length;
							DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
							out.writeInt(bytes.length);
							int offset = 0;
							int end = 0;

							while (offset < size) {
								end = ((offset + 1000) < size) ? 1000 : size - offset;
								dis.readFully(bytes, offset, end);
								out.write(bytes, offset, end);
								offset += end;
							}
							dis.close();
							System.out.println(in.readUTF());
						} else {
							out.writeBoolean(false);
							System.out.println(in.readUTF());
						}
					} else if (newThread && (msg.equals("get") || msg.equals("put"))) {
						int cmdID = in1.readInt();
						System.out.println("Command ID: " + cmdID);

						if (msg.equals("get")) {
							if (!new File(path + "/" + msg1[1]).exists())
								System.out.println("Error: File does not exist.");
							else
								System.out.println("Your File is being downloaded.");
						} else {
							if (!new File(msg1[1]).exists())
								System.out.println("Error: File does not exist.");
							else
								System.out.println("Your File is being sent");
						}

						// out1/in1 are assigned above and Thread.start() establishes
						// happens-before, so ClientThread.run() sees the correct values.
						System.out.println();
						ClientThread task = new ClientThread(threadSocket, msg, name, tport, cmdID);
						threadList.put(cmdID, task);
						task.start();
						newThread = false;
					} else if (!msg.equals("get") && !msg.equals("put")) {
						System.out.println(msg);
					}
				} else {
					line = "quit";
				}
			} catch (IOException i) {
				System.out.println(i + "\nServer forcibly closed.");
				line = "quit";
			}
		}

		try {
			System.out.println("Closing connection");
			input.close();
			out.close();
			socket.close();
		} catch (IOException ioe) {
			System.out.println(ioe);
		}
	}

	public void terminate(String name, int tport, int cmdID) {
		try {
			Socket tsocket = new Socket(name, tport);
			DataOutputStream output = new DataOutputStream(tsocket.getOutputStream());
			output.writeInt(cmdID);
			output.close();
			tsocket.close();
		} catch (UnknownHostException e) {
			e.printStackTrace();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	private class ClientThread extends Thread {
		private Socket socket = null;
		private String name;
		private String line;
		// volatile: written by main thread via setTerm(), read by this thread's run()
		private volatile boolean terminate;
		private int tport;
		private int cmdID;

		public ClientThread(Socket socket, String line, String name, int tport, int cmdID) {
			this.socket = socket;
			this.line = line;
			this.name = name;
			this.tport = tport;
			this.cmdID = cmdID;
		}

		public void run() {
			try {
				if (line.equals("get")) {
					String fileName1 = in1.readUTF();
					boolean fileExists = in1.readBoolean();

					if (fileExists) {
						int size = in1.readInt();
						byte[] bytes = new byte[size];
						FileOutputStream fos = new FileOutputStream(fileName1);
						BufferedOutputStream bos = new BufferedOutputStream(fos);
						int offset = 0;
						int end = 0;

						while (offset < size) {
							if (!terminate) {
								end = ((offset + 1000) < size) ? 1000 : size - offset;
								in1.readFully(bytes, offset, end);
								bos.write(bytes, offset, end);
								offset += end;
							} else {
								terminate(name, tport, cmdID);
								bytes = null;
								break;
							}
						}
						bos.close();

						if (bytes == null)
							new File(System.getProperty("user.dir") + "/" + fileName1).delete();
					}
				} else if (line.equals("put")) {
					String fileName = in1.readUTF();
					File file = new File(fileName);

					if (file.exists()) {
						out1.writeBoolean(true);
						byte[] bytes = new byte[(int) file.length()];
						int size = bytes.length;
						DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
						out1.writeInt(bytes.length);
						int offset = 0;
						int end = 0;

						while (offset < size) {
							if (!terminate) {
								end = ((offset + 1000) < size) ? 1000 : size - offset;
								dis.readFully(bytes, offset, end);
								out1.write(bytes, offset, end);
								offset += end;
							} else {
								terminate(name, tport, cmdID);
								bytes = null;
								break;
							}
						}
						dis.close();
					} else {
						out1.writeBoolean(false);
					}
				}

				System.out.print("\nFile transfer complete.\n\nmyftp> ");
				out1.close();
				in1.close();
				socket.close();
				threadSocket = null;
				interrupt();
			} catch (IOException i) {
				i.printStackTrace();
			}
		}

		public void setTerm(boolean term) {
			terminate = term;
		}
	}

	public static void main(String args[]) {
		if (args.length < 3) {
			System.out.println("Usage: myftp <server-host> <nport> <tport>");
			return;
		}
		String machineName = args[0];
		int nport = Integer.parseInt(args[1]);
		int tport = Integer.parseInt(args[2]);
		new myftp(machineName, nport, tport);
	}
}
